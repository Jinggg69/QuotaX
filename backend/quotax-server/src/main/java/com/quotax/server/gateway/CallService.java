package com.quotax.server.gateway;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.GatewayConstants;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.CapSettlementDTO;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.QuotaMutationDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.ReservationQuoteDTO;
import com.quotax.pojo.dto.ReservationResultDTO;
import com.quotax.pojo.dto.SnapshotDTO;
import com.quotax.pojo.dto.TerminalConflictEventDTO;
import com.quotax.pojo.dto.ValidatedCallDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.pojo.entity.ProviderReceiptEntity;
import com.quotax.pojo.entity.QuotaAccountEntity;
import com.quotax.pojo.vo.CallEstimateVO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.server.pricing.PricingPolicy;
import com.quotax.server.provider.ProviderGateway;
import com.quotax.server.provider.ProviderTimeoutException;
import com.quotax.server.quota.QuotaService;
import com.quotax.server.ratelimit.CallRateLimiter;
import com.quotax.server.ratelimit.RateLimitException;
import com.quotax.server.cost.ModelCostService;
import com.quotax.server.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CallService {
    private static final Logger log = LoggerFactory.getLogger(CallService.class);

    private final CallMapper mapper;
    private final PricingPolicy pricingPolicy;
    private final QuotaService quotaService;
    private final ProviderGateway providerGateway;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final long recoveryIntervalSeconds;
    private final ModelCostService costs;
    private final Clock clock;
    private final CallRateLimiter rateLimiter;

    // 注入调用依赖、成本估算、应用限流器及计算恢复期限的统一时钟。
    public CallService(CallMapper mapper, PricingPolicy pricingPolicy, QuotaService quotaService,
                       ProviderGateway providerGateway, TransactionTemplate transactionTemplate,
                       ApplicationEventPublisher eventPublisher, Clock clock, CallRateLimiter rateLimiter,
                       ModelCostService costs,
                       @Value("${quotax.recovery.interval-seconds:" + GatewayConstants.RECOVERY_INTERVAL_SECONDS + "}")
                       long recoveryIntervalSeconds) {
        this.mapper = mapper;
        this.pricingPolicy = pricingPolicy;
        this.quotaService = quotaService;
        this.providerGateway = providerGateway;
        this.transactionTemplate = transactionTemplate;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.costs = costs;
        this.rateLimiter = rateLimiter;
        this.recoveryIntervalSeconds = recoveryIntervalSeconds;
    }

    // 读取实时可用余额和供应商参考费用，不申请令牌、不锁账户、不创建调用记录。
    public CallEstimateVO estimate(String route, ParametersDTO parameters) {
        var quote = quote(pricingPolicy.validateAndNormalize(route, parameters));
        var usage = quote.usage();
        var balance = quotaService.balance();
        long available = Long.parseLong(balance.available());
        long shortfall = Math.max(0, quote.reservedPoints() - available);
        String estimatedCny = GatewayConstants.DEEPSEEK_PROVIDER.equals(providerGateway.providerType())
                ? costs.previewCny(providerGateway.modelName(), usage) : null;
        return new CallEstimateVO(usage.inputTokens(), usage.maxOutputTokens(), Long.toString(quote.reservedPoints()),
                balance.available(), Long.toString(shortfall), affordableLimit(quote, shortfall), estimatedCny);
    }

    // 试算和正式预占共用同一计价过程，每次都重新读取路由价格。
    private ReservationQuoteDTO quote(ValidatedCallDTO call) {
        SnapshotDTO price = pricingPolicy.current(call.routeCode());
        var usage = providerGateway.estimateUsage(call);
        long points = pricingPolicy.reserve(price, usage.inputTokens(), usage.maxOutputTokens());
        return new ReservationQuoteDTO(price, usage, points);
    }

    // 按每个输出 Token 的点数向上取整需减少的数量，仅返回能覆盖缺口的正上限。
    private static Long affordableLimit(ReservationQuoteDTO quote, long shortfall) {
        var price = quote.price();
        if (shortfall == 0 || price.mode() != SnapshotDTO.Mode.TOKEN || price.pointsPerOutputToken() <= 0) {
            return null;
        }
        long limit = quote.usage().maxOutputTokens() - Math.ceilDiv(shortfall, price.pointsPerOutputToken());
        return limit > 0 ? limit : null;
    }

    // 校验调用请求，预占额度并在事务提交后调用上游。
    public CallVO submit(CallingApplicationDTO app, String route, String requestKey, ParametersDTO parameters) {
        return submit(app, route, requestKey, parameters, null);
    }

    // 在限流和预占前拒绝不支持的演示请求，普通与演示调用共用幂等和结算流程。
    public CallVO submit(CallingApplicationDTO app, String route, String requestKey,
                         ParametersDTO parameters, DemoCallDTO.Scenario scenario) {
        if (scenario != null && !providerGateway.supportsDemoScenarios()) {
            throw new ApiException(HttpStatus.FORBIDDEN, ApiErrorCodes.DEMO_MODE_DISABLED,
                    "当前上游不支持演示调用");
        }
        String idempotencyKey = validateIdempotencyKey(requestKey);
        if (scenario == DemoCallDTO.Scenario.OVER_CAP && !GatewayConstants.ROUTE_SUMMARY.equals(route)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST,
                    "当前路由不支持费用超预占演示场景");
        }
        ValidatedCallDTO validated = pricingPolicy.validateAndNormalize(route, parameters);

        GatewayCallEntity fastExisting = mapper.findByIdempotencyKey(app.id(), idempotencyKey);
        if (fastExisting != null) {
            return verifyExisting(fastExisting, validated.fingerprint());
        }

        long retryAfter = rateLimiter.retryAfterSeconds(app.id());
        if (retryAfter > 0) {
            // 限流期间同键请求可能已提交，优先返回其结果或参数冲突。
            GatewayCallEntity concurrent = mapper.findByIdempotencyKey(app.id(), idempotencyKey);
            if (concurrent != null) {
                return verifyExisting(concurrent, validated.fingerprint());
            }
            throw new RateLimitException(retryAfter);
        }

        ReservationResultDTO reservation = reserveInTransaction(app.id(), idempotencyKey, validated);
        if (!reservation.created()) {
            return toVO(reservation.call());
        }

        GatewayCallEntity call = reservation.call();
        int claimed = mapper.markInFlight(call.requestId(), CallVO.Status.RESERVED.name(),
                CallVO.Status.IN_FLIGHT.name(), nowMicros());
        if (claimed == 0) {
            return toVO(mapper.findByRequestId(call.requestId()));
        }

        ProviderResultDTO providerResult;
        try {
            ParametersDTO normalized = new ParametersDTO(validated.normalizedText(), validated.maxOutputTokens());
            providerResult = providerGateway.invokeWithResult(
                    call.providerRequestId(), call.routeCode(), normalized, scenario);
        } catch (ProviderTimeoutException e) {
            log.warn("Upstream call timed out requestId={} providerRequestId={} appId={} route={}",
                    call.requestId(), call.providerRequestId(), call.appId(), call.routeCode());
            return markPendingReview(call.requestId(), "上游调用超时，待核验", canLookup(call));
        } catch (RuntimeException e) {
            log.warn("Upstream call threw unexpected error requestId={} providerRequestId={} appId={} route={} error={}",
                    call.requestId(), call.providerRequestId(), call.appId(), call.routeCode(),
                    e.getClass().getSimpleName());
            return markPendingReview(call.requestId(), "上游调用结果不明，待核验", canLookup(call));
        }

        return applyReceipt(call.requestId(), providerResult);
    }

    // 按请求编号查询当前应用可访问的调用记录，不存在或跨应用返回 404。
    public CallVO find(CallingApplicationDTO app, String requestId) {
        GatewayCallEntity call = mapper.findByAppAndRequestId(app.id(), requestId);
        if (call == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.CALL_NOT_FOUND, "未找到该调用记录");
        }
        return toVO(call);
    }

    // 在终态事务中保存上游追踪与成本快照并处理回执，不可查询的异常调用直接转人工。
    public CallVO applyReceipt(String requestId, ProviderResultDTO providerResult) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            QuotaAccountEntity account = quotaService.lockSharedAccount();
            GatewayCallEntity call = mapper.findByRequestIdForUpdate(requestId);
            if (call == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.CALL_NOT_FOUND, "未找到该调用记录");
            }
            CallVO.Status currentStatus = CallVO.Status.valueOf(call.status());
            if (isTerminal(currentStatus)) {
                checkTerminalConflict(call, providerResult);
                return toVO(call);
            }

            Instant now = nowMicros();
            if (providerResult == null || providerResult.receipt() == null) {
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), call.inputTokens(),
                        call.outputTokens(), call.resultText(), "未收到有效上游回执，待后台核验",
                        now, canLookup(call) ? now.plusSeconds(recoveryIntervalSeconds) : null);
                return toVO(mapper.findByRequestId(call.requestId()));
            }

            ReceiptDTO receipt = providerResult.receipt();
            if (!call.providerRequestId().equals(receipt.providerRequestId())) {
                log.warn("Receipt providerRequestId mismatch requestId={} expected={} actual={}",
                        call.requestId(), call.providerRequestId(), receipt.providerRequestId());
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), call.inputTokens(),
                        call.outputTokens(), call.resultText(), "上游回执编号不匹配，待人工核验", now, null);
                return toVO(mapper.findByRequestId(call.requestId()));
            }

            if (providerResult.trace() != null) {
                mapper.saveTrace(requestId, providerResult.trace());
                costs.record(call, providerResult);
            }
            if (receipt.outcome() == ReceiptDTO.Outcome.PROCESSING) {
                String reason = hasText(providerResult.reason()) ? providerResult.reason() : "上游仍在处理中，待核验";
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), receipt.inputTokens(),
                        receipt.outputTokens(), call.resultText(), reason,
                        now, canLookup(call) ? now.plusSeconds(recoveryIntervalSeconds) : null);
                return toVO(mapper.findByRequestId(call.requestId()));
            }

            persistReceiptIfAbsent(call.requestId(), providerResult, now);

            if (receipt.outcome() == ReceiptDTO.Outcome.FREE_FAILURE) {
                String reason = hasText(providerResult.reason())
                        ? providerResult.reason()
                        : "上游确认调用失败且无需扣费";
                QuotaMutationDTO mutation = quotaService.release(
                        account, call.appId(), call.requestId(), call.reservedPoints(), reason);
                mapper.updateReleased(call.requestId(), mutation.ledgerId(), reason,
                        mutation.bookedAt(), mutation.bookedAt());
                log.info("Call released requestId={} appId={} route={} reserved={}",
                        call.requestId(), call.appId(), call.routeCode(), call.reservedPoints());
                return toVO(mapper.findByRequestId(call.requestId()));
            }

            SnapshotDTO snapshot = snapshotOf(call);
            long calculated;
            try {
                calculated = pricingPolicy.calculateCharge(snapshot, receipt);
            } catch (IllegalArgumentException | ArithmeticException e) {
                log.warn("Invalid receipt metering requestId={} appId={} route={} error={}",
                        call.requestId(), call.appId(), call.routeCode(), e.getMessage());
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), receipt.inputTokens(),
                        receipt.outputTokens(), providerResult.result(), "上游回执计量字段异常，待人工核验",
                        now, null);
                return toVO(mapper.findByRequestId(call.requestId()));
            }

            if (calculated > call.reservedPoints()) {
                String overCapReason = "实算费用(" + calculated + ")超出预占额度("
                        + call.reservedPoints() + ")，待人工复核";
                mapper.updatePendingReview(call.requestId(), calculated, receipt.inputTokens(),
                        receipt.outputTokens(), providerResult.result(), overCapReason, now, null);
                log.warn("Call charge exceeded reservation requestId={} appId={} reserved={} calculated={}",
                        call.requestId(), call.appId(), call.reservedPoints(), calculated);
                return toVO(mapper.findByRequestId(call.requestId()));
            }

            QuotaMutationDTO mutation = quotaService.settle(
                    account, call.appId(), call.requestId(), call.reservedPoints(), calculated);
            mapper.updateSettled(call.requestId(), calculated, calculated,
                    receipt.inputTokens(), receipt.outputTokens(), mutation.ledgerId(),
                    providerResult.result(), mutation.bookedAt(), mutation.bookedAt());
            log.info("Call settled requestId={} appId={} route={} reserved={} charged={}",
                    call.requestId(), call.appId(), call.routeCode(), call.reservedPoints(), calculated);
            return toVO(mapper.findByRequestId(call.requestId()));
        }));
    }

    // 查询到期待恢复的调用记录列表，供恢复服务扫描使用。
    public List<GatewayCallEntity> findDueForRecovery(Instant now, int limit) {
        Instant staleBefore = now.minusSeconds(GatewayConstants.DISPATCH_STALE_SECONDS);
        return mapper.findDueForRecovery(now, staleBefore, limit);
    }

    // 按可选的应用、发起时间半开区间 [from, to) 和状态查询调用记录，供用量查询使用。
    public List<GatewayCallEntity> findUsage(String appId, Instant from, Instant to, CallVO.Status status, int limit) {
        return mapper.findUsage(appId, from, to, status == null ? null : status.name(), limit);
    }

    // 按全局请求编号读取调用记录，供对账复核使用。
    public GatewayCallEntity findCallByRequestId(String requestId) {
        return mapper.findByRequestId(requestId);
    }

    // 在复核事务中锁定未决的 DeepSeek 调用，按运营核实的结果走统一结算或释放流程。
    public GatewayCallEntity confirmDeepSeekInTx(String requestId, Long input, Long output) {
        quotaService.lockSharedAccount();
        GatewayCallEntity call = mapper.findByRequestIdForUpdate(requestId);
        if (call == null || !GatewayConstants.DEEPSEEK_PROVIDER.equals(call.providerType())
                || !CallVO.Status.PENDING_REVIEW.name().equals(call.status())
                || call.calculatedPoints() != null || call.nextCheckAt() != null
                || mapper.findReceiptByProviderRequestId(call.providerRequestId()) != null) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                    "仅支持尚无终态回执的 DeepSeek 待核验调用");
        }
        var outcome = input == null ? ReceiptDTO.Outcome.FREE_FAILURE : ReceiptDTO.Outcome.SUCCESS;
        String reason = input == null ? "人工核验确认上游未计费" : "人工核验补录上游用量";
        applyReceipt(requestId, new ProviderResultDTO(
                new ReceiptDTO(call.providerRequestId(), outcome, input, output), null, reason));
        return mapper.findByRequestId(requestId);
    }

    // 在调用方事务内按统一锁序执行超额调用的按预占上限结算，保留原算费用并记录差额。
    public CapSettlementDTO approveCapSettlementInTx(String requestId) {
        QuotaAccountEntity account = quotaService.lockSharedAccount();
        GatewayCallEntity call = mapper.findByRequestIdForUpdate(requestId);
        if (call == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.CALL_NOT_FOUND, "未找到该调用记录");
        }
        if (!CallVO.Status.PENDING_REVIEW.name().equals(call.status())
                || call.calculatedPoints() == null
                || call.calculatedPoints() <= call.reservedPoints()) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                    "当前调用不满足按预占上限结算条件");
        }
        long approvedPoints = call.reservedPoints();
        long originalPoints = call.calculatedPoints();
        long capDiff = Math.subtractExact(originalPoints, approvedPoints);
        QuotaMutationDTO mutation = quotaService.settle(
                account, call.appId(), call.requestId(), call.reservedPoints(), approvedPoints);
        mapper.updateSettled(call.requestId(), approvedPoints, originalPoints,
                call.inputTokens(), call.outputTokens(), mutation.ledgerId(),
                call.resultText(), mutation.bookedAt(), mutation.bookedAt());
        log.info("Call settled at reservation cap requestId={} appId={} reserved={} original={} diff={}",
                call.requestId(), call.appId(), approvedPoints, originalPoints, capDiff);
        return new CapSettlementDTO(call.requestId(), mutation.ledgerId(),
                originalPoints, approvedPoints, capDiff, mutation.bookedAt());
    }

    // 只向支持回查且与预占时一致的供应商查询，避免跨模式误查和重复生成。
    public void recover(GatewayCallEntity call) {
        Optional<ProviderResultDTO> result = canLookup(call)
                ? providerGateway.findResult(call.providerRequestId()) : Optional.empty();
        handleRecoveryLookup(call.requestId(), result);
    }

    // 当前仅模拟上游支持按本地派发编号回查。
    private boolean canLookup(GatewayCallEntity call) {
        return GatewayConstants.MOCK_PROVIDER.equals(call.providerType())
                && call.providerType().equals(providerGateway.providerType());
    }

    // 无法回查的请求保留冻结并交由人工核验，已有的人工待办不会重新进入轮询。
    public CallVO handleRecoveryLookup(String requestId, Optional<ProviderResultDTO> result) {
        if (result.isPresent()) {
            return applyReceipt(requestId, result.get());
        }
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            quotaService.lockSharedAccount();
            GatewayCallEntity call = mapper.findByRequestIdForUpdate(requestId);
            if (call == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.CALL_NOT_FOUND, "未找到该调用记录");
            }
            if (isTerminal(CallVO.Status.valueOf(call.status()))) {
                return toVO(call);
            }
            Instant now = nowMicros();
            Instant overdueAt = call.createdAt().plus(GatewayConstants.OVERDUE_REVIEW_HOURS, ChronoUnit.HOURS);
            if (CallVO.Status.PENDING_REVIEW.name().equals(call.status()) && call.nextCheckAt() == null) {
                return toVO(call);
            }
            if (!canLookup(call)) {
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), call.inputTokens(),
                        call.outputTokens(), call.resultText(), "当前无法按派发编号回查，请人工核验", now, null);
            } else if (!now.isBefore(overdueAt)) {
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), call.inputTokens(),
                        call.outputTokens(), call.resultText(), "核验超过 24 小时仍未获得终态回执，待运营跟进",
                        now, null);
            } else {
                mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), call.inputTokens(),
                        call.outputTokens(), call.resultText(), "上游回执暂不可用，继续冻结等待重试核验",
                        now, now.plusSeconds(recoveryIntervalSeconds));
            }
            return toVO(mapper.findByRequestId(call.requestId()));
        }));
    }

    // 在短事务内重新计价、锁定账户并校验幂等，按实际可用额度预占并保存快照。
    private ReservationResultDTO reserveInTransaction(String appId, String idempotencyKey, ValidatedCallDTO validated) {
        try {
            return Objects.requireNonNull(transactionTemplate.execute(status -> {
                var quote = quote(validated);
                SnapshotDTO snapshot = quote.price();
                long reservedPoints = quote.reservedPoints();

                QuotaAccountEntity account = quotaService.lockSharedAccount();
                GatewayCallEntity existing = mapper.findByIdempotencyKeyForUpdate(appId, idempotencyKey);
                if (existing != null) {
                    verifyFingerprint(existing, validated.fingerprint());
                    return new ReservationResultDTO(existing, false);
                }

                String requestId = UUID.randomUUID().toString();
                String providerRequestId = UUID.randomUUID().toString();
                QuotaMutationDTO mutation = quotaService.reserve(account, appId, requestId, reservedPoints);

                GatewayCallEntity call = new GatewayCallEntity(
                        requestId, appId, idempotencyKey, validated.routeCode(), validated.fingerprint(),
                        snapshot.version(), snapshot.mode().name(), snapshot.fixedPoints(),
                        snapshot.pointsPerInputToken(), snapshot.pointsPerOutputToken(),
                        reservedPoints, null, null, null, null,
                        providerRequestId, CallVO.Status.RESERVED.name(),
                        mutation.ledgerId(), null, null, null,
                        mutation.bookedAt(), mutation.bookedAt(), null, null,
                        providerGateway.providerType(), providerGateway.modelName(), null, null, null, null);
                mapper.insertCall(call);
                log.info("Call reserved requestId={} providerRequestId={} appId={} route={} reserved={}",
                        requestId, providerRequestId, appId, validated.routeCode(), reservedPoints);
                return new ReservationResultDTO(call, true);
            }));
        } catch (DuplicateKeyException e) {
            GatewayCallEntity existing = mapper.findByIdempotencyKey(appId, idempotencyKey);
            if (existing != null) {
                verifyFingerprint(existing, validated.fingerprint());
                return new ReservationResultDTO(existing, false);
            }
            throw e;
        }
    }

    // 在短事务内将未决调用转为待核验状态并保留冻结额度。
    private CallVO markPendingReview(String requestId, String reason, boolean scheduleRetry) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            quotaService.lockSharedAccount();
            GatewayCallEntity call = mapper.findByRequestIdForUpdate(requestId);
            if (call == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.CALL_NOT_FOUND, "未找到该调用记录");
            }
            if (isTerminal(CallVO.Status.valueOf(call.status()))) {
                return toVO(call);
            }
            Instant now = nowMicros();
            Instant nextCheckAt = scheduleRetry ? now.plusSeconds(recoveryIntervalSeconds) : null;
            mapper.updatePendingReview(call.requestId(), call.calculatedPoints(), call.inputTokens(),
                    call.outputTokens(), call.resultText(), reason, now, nextCheckAt);
            return toVO(mapper.findByRequestId(call.requestId()));
        }));
    }

    // 持久化尚未落库的终态上游回执，供恢复重算与后续对账追溯。
    private void persistReceiptIfAbsent(String requestId, ProviderResultDTO providerResult, Instant receivedAt) {
        ReceiptDTO receipt = providerResult.receipt();
        if (mapper.findReceiptByProviderRequestId(receipt.providerRequestId()) != null) {
            return;
        }
        ProviderReceiptEntity entity = new ProviderReceiptEntity(
                UUID.randomUUID().toString(),
                receipt.providerRequestId(),
                requestId,
                receipt.outcome().name(),
                receipt.inputTokens(),
                receipt.outputTokens(),
                providerResult.result(),
                providerResult.reason(),
                receivedAt);
        mapper.insertReceipt(entity);
    }

    // 当调用已处于终态时检查后到回执是否冲突，冲突时记录告警、发布对账事件并保留原账务结果。
    private void checkTerminalConflict(GatewayCallEntity call, ProviderResultDTO providerResult) {
        if (providerResult == null || providerResult.receipt() == null) {
            return;
        }
        ReceiptDTO incoming = providerResult.receipt();
        ProviderReceiptEntity saved = mapper.findReceiptByProviderRequestId(call.providerRequestId());
        if (saved != null && (!saved.outcome().equals(incoming.outcome().name())
                || !Objects.equals(saved.inputTokens(), incoming.inputTokens())
                || !Objects.equals(saved.outputTokens(), incoming.outputTokens()))) {
            log.warn("Conflicting receipt received for terminal call requestId={} status={} savedOutcome={} incomingOutcome={}",
                    call.requestId(), call.status(), saved.outcome(), incoming.outcome());
            eventPublisher.publishEvent(new TerminalConflictEventDTO(
                    call.requestId(), call.providerRequestId(), saved.id(), call.status(),
                    saved.outcome(), incoming.outcome().name(),
                    saved.inputTokens(), saved.outputTokens(),
                    incoming.inputTokens(), incoming.outputTokens(),
                    nowMicros()));
        }
    }

    // 校验幂等键非空且不超过最大长度。
    private static String validateIdempotencyKey(String requestKey) {
        if (requestKey == null || requestKey.isBlank()
                || requestKey.length() > GatewayConstants.IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST,
                    "幂等键不能为空且长度不能超过 " + GatewayConstants.IDEMPOTENCY_KEY_MAX_LENGTH + " 字符");
        }
        return requestKey;
    }

    // 校对既有记录指纹并在一致时转换为接口响应。
    private static CallVO verifyExisting(GatewayCallEntity existing, String fingerprint) {
        verifyFingerprint(existing, fingerprint);
        return toVO(existing);
    }

    // 核对同幂等键请求的指纹是否一致，不一致时返回 409 冲突。
    private static void verifyFingerprint(GatewayCallEntity existing, String fingerprint) {
        if (!existing.requestFingerprint().equals(fingerprint)) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.IDEMPOTENCY_CONFLICT,
                    "同一幂等键已用于不同的路由或请求参数");
        }
    }

    // 判断调用状态是否已经到达不可逆终态。
    private static boolean isTerminal(CallVO.Status status) {
        return status == CallVO.Status.SETTLED || status == CallVO.Status.RELEASED;
    }

    // 从调用记录还原预占时保存的历史计价快照。
    private static SnapshotDTO snapshotOf(GatewayCallEntity call) {
        return new SnapshotDTO(
                call.pricingVersion(),
                SnapshotDTO.Mode.valueOf(call.pricingMode()),
                call.fixedPoints(),
                call.pointsPerInputToken(),
                call.pointsPerOutputToken());
    }

    // 将调用数据库记录转换为面向外部的 CallVO 响应。
    private static CallVO toVO(GatewayCallEntity call) {
        return toCallVO(call, true);
    }

    // 将调用记录转换为 CallVO，可按需排除业务结果正文，供用量查询等模块复用。
    public static CallVO toCallVO(GatewayCallEntity call, boolean includeResult) {
        return new CallVO(
                call.requestId(),
                call.idempotencyKey(),
                CallVO.Status.valueOf(call.status()),
                Long.toString(call.reservedPoints()),
                call.chargedPoints() == null ? null : Long.toString(call.chargedPoints()),
                call.inputTokens(),
                call.outputTokens(),
                call.settlementLedgerId(),
                includeResult ? call.resultText() : null,
                call.reason());
    }

    // 获取截断到微秒精度的当前时间，与 MySQL TIMESTAMP(6) 对齐。
    private Instant nowMicros() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    // 判断字符串是否包含非空白内容。
    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }
}
