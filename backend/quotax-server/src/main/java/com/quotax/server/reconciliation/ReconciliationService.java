package com.quotax.server.reconciliation;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.ApiErrorCodes;
import com.quotax.common.BillingConstants;
import com.quotax.common.GatewayConstants;
import com.quotax.common.QuotaConstants;
import com.quotax.common.ReconciliationConstants;
import com.quotax.pojo.dto.ActionDTO;
import com.quotax.pojo.dto.CallLedgerCheckDTO;
import com.quotax.pojo.dto.CapSettlementDTO;
import com.quotax.pojo.dto.OverCapCallDTO;
import com.quotax.pojo.dto.OverdueCallDTO;
import com.quotax.pojo.dto.ReceiptCallCheckDTO;
import com.quotax.pojo.dto.StatementAuditDTO;
import com.quotax.pojo.dto.TerminalConflictEventDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.pojo.entity.ReconciliationActionEntity;
import com.quotax.pojo.entity.ReconciliationDiffEntity;
import com.quotax.pojo.vo.DifferenceVO;
import com.quotax.server.billing.BillingService;
import com.quotax.server.gateway.CallService;
import com.quotax.server.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private static final String TERMINAL_CONFLICT_PREFIX =
            ReconciliationConstants.RULE_RECEIPT_CALL_MISMATCH + ":CONFLICT:";
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final ReconciliationMapper mapper;
    private final CallService callService;
    private final BillingService billingService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final boolean enabled;

    // 注入对账持久化、网关、账单、事务模板、序列化器、时钟与定时开关。
    public ReconciliationService(ReconciliationMapper mapper, CallService callService,
                                 BillingService billingService,
                                 TransactionTemplate transactionTemplate, ObjectMapper objectMapper,
                                 Clock clock, @Value("${quotax.reconciliation.enabled:true}") boolean enabled) {
        this.mapper = mapper;
        this.callService = callService;
        this.billingService = billingService;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.enabled = enabled;
    }

    // 查询全部对账差异及其关联证据。
    public List<DifferenceVO> differences() {
        return differences(null);
    }

    // 按可选状态查询对账差异，待处理排在前面并按更新时间倒序返回。
    public List<DifferenceVO> differences(String status) {
        String normalized = normalizeStatusFilter(status);
        return mapper.findDiffs(normalized, ReconciliationConstants.DIFF_MAX_ROWS).stream()
                .map(this::toVO)
                .toList();
    }

    // 手动或定时触发一次对账扫描，生成或更新差异待办，并发布无阻断差异的草稿日账单。
    public List<DifferenceVO> scan(LocalDate targetBookDay) {
        Instant now = nowMicros();
        scanOverCapCalls(now);
        scanOverduePendingCalls(now);
        scanReceiptCallMismatches(now);
        scanCallLedgerMismatches(now);
        scanStatements(targetBookDay, now);
        publishEligibleDrafts(targetBookDay);
        return differences(null);
    }

    // 处理复核、用量确认、按上限结算或重建草稿，按操作号幂等并留存审计记录。
    public DifferenceVO act(String operator, String id, ActionDTO action) {
        String operationId = action.operationId().strip();
        String reason = action.reason().strip();
        ReconciliationDiffEntity diff = mapper.findDiffById(id);
        if (diff == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.RECON_DIFF_NOT_FOUND, "未找到该对账差异记录");
        }
        if (action.type() == ActionDTO.ActionType.CONFIRM_USAGE || action.type() == ActionDTO.ActionType.CONFIRM_FREE) {
            return confirmDeepSeek(operator, diff, action, operationId, reason);
        }
        if (action.inputTokens() != null || action.outputTokens() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "该动作不接受用量参数");
        }
        ReconciliationActionEntity existing = mapper.findActionByOperationId(id, operationId);
        if (existing != null) {
            return verifyExistingAction(existing, id, action.type(), reason);
        }

        return switch (action.type()) {
            case APPROVE_CAP -> handleApproveCap(operator, diff, operationId, reason);
            case REBUILD_DRAFT -> handleRebuildDraft(operator, diff, operationId, reason);
            case RECHECK -> handleRecheck(operator, diff, operationId, reason);
            default -> throw new IllegalArgumentException("不支持的对账操作");
        };
    }

    // 人工确认外部凭证、入账并关闭待办，超出预占的费用保留冻结并转入已有上限审批。
    private DifferenceVO confirmDeepSeek(String operator, ReconciliationDiffEntity diff, ActionDTO action,
                                         String operationId, String reason) {
        boolean usage = action.type() == ActionDTO.ActionType.CONFIRM_USAGE;
        if (usage && (action.inputTokens() == null || action.inputTokens() <= 0
                || action.outputTokens() == null || action.outputTokens() < 0)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "输入量必须为正整数，输出量必须为非负整数");
        }
        if (!usage && (action.inputTokens() != null || action.outputTokens() != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "确认未计费不能传用量");
        }
        if (!ReconciliationConstants.RULE_OVERDUE_PENDING_REVIEW.equals(diff.rule()) || diff.requestId() == null) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED, "仅限待核验调用");
        }
        try {
            return Objects.requireNonNull(transactionTemplate.execute(status -> {
                GatewayCallEntity call = callService.confirmDeepSeekInTx(diff.requestId(), action.inputTokens(), action.outputTokens());
                ReconciliationDiffEntity locked = mapper.findDiffByIdForUpdate(diff.id());
                if (locked == null || !ReconciliationConstants.STATUS_OPEN.equals(locked.status())) {
                    throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED, "待办已关闭");
                }
                Instant now = nowMicros();
                String actionId = UUID.randomUUID().toString();
                mapper.insertAction(new ReconciliationActionEntity(actionId, locked.id(), operationId, action.type().name(),
                        operator, reason, locked.status(), ReconciliationConstants.STATUS_RESOLVED, call.calculatedPoints(),
                        call.chargedPoints(), null, call.settlementLedgerId(), now));
                var evidence = appendEvidence(parseEvidence(locked.evidenceIds()), actionId, call.settlementLedgerId());
                mapper.resolveDiff(locked.id(), serializeEvidence(evidence), now, now);
                if (call.calculatedPoints() > call.reservedPoints()) {
                    String rule = ReconciliationConstants.RULE_OVER_CAP_CHARGE;
                    upsertDiff(dedupKey(rule, call.requestId()), rule, call.requestId(), null,
                            call.calculatedPoints().toString(), Long.toString(call.reservedPoints()), evidence, now);
                }
                return toVO(mapper.findDiffById(locked.id()));
            }));
        } catch (ApiException | DuplicateKeyException failure) {
            ReconciliationActionEntity existing = mapper.findActionByOperationId(diff.id(), operationId);
            if (existing == null) {
                throw failure;
            }
            GatewayCallEntity saved = callService.findCallByRequestId(diff.requestId());
            if (usage && (!Objects.equals(saved.inputTokens(), action.inputTokens())
                    || !Objects.equals(saved.outputTokens(), action.outputTokens()))) {
                throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_CONFLICT, "同一操作号对应的用量不同");
            }
            return verifyExistingAction(existing, diff.id(), action.type(), reason);
        }
    }

    // 监听网关发布的终态回执冲突事件，记录或刷新人工核查待办并保留原账务结果。
    @EventListener
    void onTerminalConflict(TerminalConflictEventDTO event) {
        String dedupKey = TERMINAL_CONFLICT_PREFIX + event.requestId();
        String expected = formatReceiptExpectation(event.savedOutcome(), event.savedInputTokens(), event.savedOutputTokens());
        String actual = formatReceiptExpectation(event.incomingOutcome(), event.incomingInputTokens(), event.incomingOutputTokens());
        List<String> evidence = nonBlankList(event.requestId(), event.receiptId(), event.providerRequestId());
        upsertDiff(dedupKey, ReconciliationConstants.RULE_RECEIPT_CALL_MISMATCH, event.requestId(), null,
                expected, actual, evidence, event.occurredAt());
    }

    // 按固定间隔自动执行全量对账扫描并发布符合条件的草稿日账单。
    @Scheduled(fixedDelayString = "${quotax.reconciliation.fixed-delay-ms:"
            + ReconciliationConstants.SCAN_FIXED_DELAY_MS + "}")
    void scheduledScan() {
        if (!enabled) {
            return;
        }
        try {
            scan(null);
        } catch (RuntimeException e) {
            log.warn("Scheduled reconciliation scan failed error={}", e.getClass().getSimpleName());
        }
    }

    // 扫描实算费用超出预占额度的挂起调用并同步差异待办（AC-12）。
    private void scanOverCapCalls(Instant now) {
        Set<String> activeKeys = new HashSet<>();
        for (OverCapCallDTO item : mapper.findOverCapCalls()) {
            String key = dedupKey(ReconciliationConstants.RULE_OVER_CAP_CHARGE, item.requestId());
            activeKeys.add(key);
            List<String> evidence = nonBlankList(item.requestId(), item.providerReceiptId(), item.reserveLedgerId());
            upsertDiff(key, ReconciliationConstants.RULE_OVER_CAP_CHARGE, item.requestId(), null,
                    Long.toString(item.calculatedPoints()), Long.toString(item.reservedPoints()), evidence, now);
        }
        resolveMissingOpenDiffs(ReconciliationConstants.RULE_OVER_CAP_CHARGE, null, activeKeys, now);
    }

    // 扫描超期或停止轮询的挂起调用，附带远端凭证并区分需要人工确认的 DeepSeek 调用。
    private void scanOverduePendingCalls(Instant now) {
        Instant overdueBefore = now.minus(GatewayConstants.OVERDUE_REVIEW_HOURS, ChronoUnit.HOURS);
        Set<String> activeKeys = new HashSet<>();
        for (OverdueCallDTO item : mapper.findOverduePendingCalls(overdueBefore)) {
            String key = dedupKey(ReconciliationConstants.RULE_OVERDUE_PENDING_REVIEW, item.requestId());
            activeKeys.add(key);
            List<String> evidence = nonBlankList(item.requestId(), item.providerRequestId(), item.reserveLedgerId(),
                    item.upstreamResponseId());
            String actual = GatewayConstants.DEEPSEEK_PROVIDER.equals(item.providerType())
                    ? "DEEPSEEK_PENDING_REVIEW" : item.status();
            upsertDiff(key, ReconciliationConstants.RULE_OVERDUE_PENDING_REVIEW, item.requestId(), null,
                    "TERMINAL", actual, evidence, now);
        }
        resolveMissingOpenDiffs(ReconciliationConstants.RULE_OVERDUE_PENDING_REVIEW, null, activeKeys, now);
    }

    // 扫描上游回执结果与调用终态不一致的记录并同步差异待办。
    private void scanReceiptCallMismatches(Instant now) {
        Set<String> activeKeys = new HashSet<>();
        for (ReceiptCallCheckDTO item : mapper.findReceiptCallMismatches(
                QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION)) {
            String key = dedupKey(ReconciliationConstants.RULE_RECEIPT_CALL_MISMATCH, item.requestId());
            activeKeys.add(key);
            List<String> evidence = nonBlankList(item.requestId(), item.receiptId(),
                    item.bookDay() == null ? null : item.bookDay().toString());
            upsertDiff(key, ReconciliationConstants.RULE_RECEIPT_CALL_MISMATCH, item.requestId(), item.bookDay(),
                    item.receiptOutcome(), item.callStatus(), evidence, now);
        }
        resolveMissingOpenDiffs(ReconciliationConstants.RULE_RECEIPT_CALL_MISMATCH, null, activeKeys, now);
    }

    // 扫描调用记录与结算或释放流水缺失、金额不一致或重复终态的异常。
    private void scanCallLedgerMismatches(Instant now) {
        Set<String> activeKeys = new HashSet<>();
        List<CallLedgerCheckDTO> items = new ArrayList<>();
        items.addAll(mapper.findCallLedgerMismatches(
                QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION, QuotaConstants.RELEASE_ACTION));
        items.addAll(mapper.findOrphanSettleLedgers(
                QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION));

        for (CallLedgerCheckDTO item : items) {
            String key = dedupKey(ReconciliationConstants.RULE_CALL_LEDGER_MISMATCH, item.requestId());
            activeKeys.add(key);
            String expected;
            String actual;
            if (item.settleLedgerId() != null && item.releaseLedgerId() != null) {
                expected = "SINGLE_TERMINAL_LEDGER";
                actual = "DUPLICATE_SETTLE_AND_RELEASE";
            } else if ("MISSING_CALL".equals(item.callStatus())) {
                expected = "SETTLED_CALL";
                actual = "MISSING_CALL";
            } else if (item.settleLedgerId() == null) {
                expected = item.callChargedPoints() == null ? "SETTLE_LEDGER" : Long.toString(item.callChargedPoints());
                actual = "MISSING_SETTLE_LEDGER";
            } else if (!"SETTLED".equals(item.callStatus())) {
                expected = "SETTLED";
                actual = item.callStatus();
            } else if (!Objects.equals(item.callChargedPoints(), item.settleChargedPoints())) {
                expected = item.settleChargedPoints() == null ? "0" : Long.toString(item.settleChargedPoints());
                actual = item.callChargedPoints() == null ? "NULL" : Long.toString(item.callChargedPoints());
            } else {
                expected = item.callCalculatedPoints() == null ? "0" : Long.toString(item.callCalculatedPoints());
                actual = item.callChargedPoints() == null ? "NULL" : Long.toString(item.callChargedPoints());
            }
            List<String> evidence = nonBlankList(item.requestId(), item.settleLedgerId(),
                    item.releaseLedgerId(), item.receiptId());
            upsertDiff(key, ReconciliationConstants.RULE_CALL_LEDGER_MISMATCH, item.requestId(),
                    item.settleBookDay(), expected, actual, evidence, now);
        }
        resolveMissingOpenDiffs(ReconciliationConstants.RULE_CALL_LEDGER_MISMATCH, null, activeKeys, now);
    }

    // 核对日账单头、账单明细快照与当日结算流水的一致性，并在不一致时记录或刷新差异（AC-09）。
    private void scanStatements(LocalDate targetBookDay, Instant now) {
        Set<String> activeKeys = new HashSet<>();
        List<StatementAuditDTO> audits = mapper.findStatementAudits(
                QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION,
                targetBookDay, BillingConstants.STATEMENT_MAX_ROWS);

        for (StatementAuditDTO audit : audits) {
            boolean mismatched = audit.statementChargedPoints() != audit.ledgerChargedPoints()
                    || audit.statementLineCount() != audit.ledgerCount()
                    || audit.lineRowCount() != audit.ledgerCount()
                    || audit.lineChargedPoints() != audit.ledgerChargedPoints()
                    || audit.missingInLinesCount() > 0
                    || audit.extraInLinesCount() > 0;
            if (!mismatched) {
                continue;
            }
            String key = dedupKey(ReconciliationConstants.RULE_STATEMENT_LEDGER_MISMATCH,
                    audit.bookDay().toString());
            activeKeys.add(key);
            List<String> evidence = new ArrayList<>();
            evidence.add(audit.bookDay().toString());
            evidence.addAll(mapper.findStatementMismatchLedgerIds(
                    QuotaConstants.SHARED_ACCOUNT_ID, QuotaConstants.SETTLE_ACTION,
                    audit.bookDay(), ReconciliationConstants.STATEMENT_EVIDENCE_LIMIT));
            upsertDiff(key, ReconciliationConstants.RULE_STATEMENT_LEDGER_MISMATCH, null, audit.bookDay(),
                    Long.toString(audit.ledgerChargedPoints()), Long.toString(audit.statementChargedPoints()),
                    evidence, now);
        }
        resolveMissingOpenDiffs(ReconciliationConstants.RULE_STATEMENT_LEDGER_MISMATCH,
                targetBookDay, activeKeys, now);
    }

    // 检查草稿日账单是否存在关联待处理差异，无差异时将其推进为已发布状态。
    private void publishEligibleDrafts(LocalDate targetBookDay) {
        for (LocalDate bookDay : mapper.findDraftStatementDays(targetBookDay)) {
            if (mapper.countOpenDiffsByBookDay(bookDay) == 0) {
                billingService.publish(bookDay);
            }
        }
    }

    // 在严格统一加锁顺序的单事务内执行按预占上限结算、写入审核审计记录并关闭差异待办（AC-12）。
    private DifferenceVO handleApproveCap(String operator, ReconciliationDiffEntity diff,
                                          String operationId, String reason) {
        if (!ReconciliationConstants.RULE_OVER_CAP_CHARGE.equals(diff.rule())
                || !ReconciliationConstants.STATUS_OPEN.equals(diff.status())
                || diff.requestId() == null) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                    "仅待处理的超预占费用差异支持按上限结算");
        }
        try {
            return Objects.requireNonNull(transactionTemplate.execute(status -> {
                CapSettlementDTO settled = callService.approveCapSettlementInTx(diff.requestId());
                ReconciliationDiffEntity locked = mapper.findDiffByIdForUpdate(diff.id());
                if (locked == null) {
                    throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.RECON_DIFF_NOT_FOUND, "未找到该对账差异记录");
                }
                if (!ReconciliationConstants.STATUS_OPEN.equals(locked.status())) {
                    throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                            "该差异待办已处理，不能重复按上限结算");
                }
                Instant now = nowMicros();
                String actionId = UUID.randomUUID().toString();
                List<String> updatedEvidence = appendEvidence(parseEvidence(locked.evidenceIds()),
                        settled.settlementLedgerId(), actionId);
                mapper.insertAction(new ReconciliationActionEntity(
                        actionId, locked.id(), operationId, ActionDTO.ActionType.APPROVE_CAP.name(),
                        operator, reason, locked.status(), ReconciliationConstants.STATUS_RESOLVED,
                        settled.originalCalculatedPoints(), settled.approvedChargedPoints(),
                        settled.capDiffPoints(), settled.settlementLedgerId(), now));
                mapper.resolveDiff(locked.id(), serializeEvidence(updatedEvidence), now, now);
                log.info("Approved cap settlement diffId={} requestId={} original={} approved={} diff={} operator={}",
                        locked.id(), diff.requestId(), settled.originalCalculatedPoints(),
                        settled.approvedChargedPoints(), settled.capDiffPoints(), operator);
                return toVO(Objects.requireNonNull(mapper.findDiffById(locked.id())));
            }));
        } catch (ApiException | DuplicateKeyException e) {
            ReconciliationActionEntity raced = mapper.findActionByOperationId(diff.id(), operationId);
            if (raced != null) {
                return verifyExistingAction(raced, diff.id(), ActionDTO.ActionType.APPROVE_CAP, reason);
            }
            throw e;
        }
    }

    // 重建不一致的草稿日账单，重新核对并在无差异时自动发布，同时记录运营审计。
    private DifferenceVO handleRebuildDraft(String operator, ReconciliationDiffEntity diff,
                                            String operationId, String reason) {
        if (!ReconciliationConstants.RULE_STATEMENT_LEDGER_MISMATCH.equals(diff.rule())
                || !ReconciliationConstants.STATUS_OPEN.equals(diff.status())
                || diff.bookDay() == null) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                    "仅待处理的账单草稿差异支持重建草稿");
        }
        billingService.rebuildDraft(diff.bookDay());
        Instant now = nowMicros();
        scanStatements(diff.bookDay(), now);
        publishEligibleDrafts(diff.bookDay());
        ReconciliationDiffEntity after = Objects.requireNonNull(mapper.findDiffById(diff.id()));
        recordActionIdempotent(diff.id(), operationId, ActionDTO.ActionType.REBUILD_DRAFT,
                operator, reason, diff.status(), after.status(), now);
        return toVO(after);
    }

    // 超期调用按原供应商能力回查，终态冲突由人工复核关闭，其余规则重跑对账。
    private DifferenceVO handleRecheck(String operator, ReconciliationDiffEntity diff,
                                       String operationId, String reason) {
        if (!ReconciliationConstants.STATUS_OPEN.equals(diff.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                    "仅待处理的差异支持复核操作");
        }
        Instant now = nowMicros();
        if (diff.dedupKey().startsWith(TERMINAL_CONFLICT_PREFIX)) {
            return resolveConflictByRecheck(operator, diff, operationId, reason, now);
        }
        if (ReconciliationConstants.RULE_OVERDUE_PENDING_REVIEW.equals(diff.rule()) && diff.requestId() != null) {
            GatewayCallEntity call = callService.findCallByRequestId(diff.requestId());
            if (call != null) {
                callService.recover(call);
            }
        }
        scan(diff.bookDay());
        ReconciliationDiffEntity after = Objects.requireNonNull(mapper.findDiffById(diff.id()));
        recordActionIdempotent(diff.id(), operationId, ActionDTO.ActionType.RECHECK,
                operator, reason, diff.status(), after.status(), now);
        return toVO(after);
    }

    // 经运营人工复核后关闭终态回执冲突待办并写入审计记录。
    private DifferenceVO resolveConflictByRecheck(String operator, ReconciliationDiffEntity diff,
                                                  String operationId, String reason, Instant now) {
        try {
            return Objects.requireNonNull(transactionTemplate.execute(status -> {
                ReconciliationDiffEntity locked = mapper.findDiffByIdForUpdate(diff.id());
                if (locked == null) {
                    throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.RECON_DIFF_NOT_FOUND, "未找到该对账差异记录");
                }
                if (!ReconciliationConstants.STATUS_OPEN.equals(locked.status())) {
                    throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_NOT_ALLOWED,
                            "该差异待办已关闭");
                }
                String actionId = UUID.randomUUID().toString();
                List<String> updatedEvidence = appendEvidence(parseEvidence(locked.evidenceIds()), actionId);
                mapper.insertAction(new ReconciliationActionEntity(
                        actionId, locked.id(), operationId, ActionDTO.ActionType.RECHECK.name(),
                        operator, reason, locked.status(), ReconciliationConstants.STATUS_RESOLVED,
                        null, null, null, null, now));
                mapper.resolveDiff(locked.id(), serializeEvidence(updatedEvidence), now, now);
                return toVO(Objects.requireNonNull(mapper.findDiffById(locked.id())));
            }));
        } catch (ApiException | DuplicateKeyException e) {
            ReconciliationActionEntity raced = mapper.findActionByOperationId(diff.id(), operationId);
            if (raced != null) {
                return verifyExistingAction(raced, diff.id(), ActionDTO.ActionType.RECHECK, reason);
            }
            throw e;
        }
    }

    // 写入非资金类的差异处理审计记录，若同一操作号并发提交则按幂等规则校验。
    private void recordActionIdempotent(String diffId, String operationId, ActionDTO.ActionType type,
                                        String operator, String reason, String beforeStatus,
                                        String afterStatus, Instant now) {
        try {
            mapper.insertAction(new ReconciliationActionEntity(
                    UUID.randomUUID().toString(), diffId, operationId, type.name(),
                    operator, reason, beforeStatus, afterStatus, null, null, null, null, now));
        } catch (DuplicateKeyException e) {
            ReconciliationActionEntity raced = mapper.findActionByOperationId(diffId, operationId);
            if (raced != null) {
                verifyExistingAction(raced, diffId, type, reason);
                return;
            }
            throw e;
        }
    }

    // 按去重键幂等新增或刷新对账差异，确保同一差异重复扫描只保留一条记录。
    private void upsertDiff(String dedupKey, String rule, String requestId, LocalDate bookDay,
                            String expected, String actual, List<String> evidenceIds, Instant now) {
        String encodedEvidence = serializeEvidence(evidenceIds);
        ReconciliationDiffEntity existing = mapper.findDiffByDedupKey(dedupKey);
        if (existing != null) {
            mapper.refreshDiffOnScan(existing.id(), ReconciliationConstants.STATUS_OPEN,
                    requestId, bookDay, expected, actual, encodedEvidence, now, now);
            return;
        }
        try {
            mapper.insertDiff(new ReconciliationDiffEntity(
                    UUID.randomUUID().toString(), dedupKey, rule, ReconciliationConstants.STATUS_OPEN,
                    requestId, bookDay, expected, actual, encodedEvidence, 1L, now, now, null, now));
        } catch (DuplicateKeyException e) {
            ReconciliationDiffEntity raced = mapper.findDiffByDedupKey(dedupKey);
            if (raced != null) {
                mapper.refreshDiffOnScan(raced.id(), ReconciliationConstants.STATUS_OPEN,
                        requestId, bookDay, expected, actual, encodedEvidence, now, now);
            }
        }
    }

    // 将本次扫描中已不再命中的自动检测待办标记为已解决，保留需人工确认的终态冲突待办。
    private void resolveMissingOpenDiffs(String rule, LocalDate bookDay, Set<String> activeKeys, Instant now) {
        List<ReconciliationDiffEntity> openDiffs = bookDay == null
                ? mapper.findOpenDiffsByRule(rule)
                : mapper.findOpenDiffsByRuleAndBookDay(rule, bookDay);
        for (ReconciliationDiffEntity diff : openDiffs) {
            if (diff.dedupKey().startsWith(TERMINAL_CONFLICT_PREFIX)) {
                continue;
            }
            if (!activeKeys.contains(diff.dedupKey())) {
                mapper.resolveDiff(diff.id(), diff.evidenceIds(), now, now);
            }
        }
    }

    // 校对同操作号的历史处理记录参数，一致时返回当前差异，不一致时抛出 409 冲突。
    private DifferenceVO verifyExistingAction(ReconciliationActionEntity existing, String diffId,
                                              ActionDTO.ActionType type, String reason) {
        if (!existing.actionType().equals(type.name()) || !existing.reason().equals(reason)) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.RECON_ACTION_CONFLICT,
                    "同一操作号已用于不同的差异处理类型或原因");
        }
        return toVO(Objects.requireNonNull(mapper.findDiffById(diffId)));
    }

    // 校验并规范化差异列表的状态筛选参数。
    private static String normalizeStatusFilter(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.strip().toUpperCase();
        if (!ReconciliationConstants.STATUS_OPEN.equals(normalized)
                && !ReconciliationConstants.STATUS_RESOLVED.equals(normalized)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "无效的差异状态筛选值");
        }
        return normalized;
    }

    // 构造规则与目标键组成的唯一去重键。
    private static String dedupKey(String rule, String target) {
        return rule + ":" + target;
    }

    // 将回执结果与可选 Token 用量拼成简明的对比值字符串。
    private static String formatReceiptExpectation(String outcome, Long inputTokens, Long outputTokens) {
        if (inputTokens == null && outputTokens == null) {
            return outcome;
        }
        return outcome + "(" + (inputTokens == null ? 0 : inputTokens) + "/"
                + (outputTokens == null ? 0 : outputTokens) + ")";
    }

    // 过滤空值并按原顺序去重生成证据编号列表。
    private static List<String> nonBlankList(String... values) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                set.add(value);
            }
        }
        return new ArrayList<>(set);
    }

    // 在既有证据列表末尾追加新的关联编号并去重。
    private static List<String> appendEvidence(List<String> existing, String... additions) {
        LinkedHashSet<String> set = new LinkedHashSet<>(existing);
        for (String addition : additions) {
            if (addition != null && !addition.isBlank()) {
                set.add(addition);
            }
        }
        return new ArrayList<>(set);
    }

    // 将证据编号列表序列化为 JSON 字符串落库。
    private String serializeEvidence(List<String> evidenceIds) {
        try {
            return objectMapper.writeValueAsString(evidenceIds);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化对账证据编号失败", e);
        }
    }

    // 将库中保存的 JSON 字符串反序列化为证据编号列表。
    private List<String> parseEvidence(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(raw, STRING_LIST_TYPE);
        } catch (JsonProcessingException e) {
            return List.of(raw);
        }
    }

    // 将数据库差异实体转换为接口返回的 DifferenceVO。
    private DifferenceVO toVO(ReconciliationDiffEntity entity) {
        return new DifferenceVO(
                entity.id(),
                entity.rule(),
                entity.status(),
                entity.expectedValue(),
                entity.actualValue(),
                parseEvidence(entity.evidenceIds()));
    }

    // 获取截断到微秒精度的当前时间，与 MySQL TIMESTAMP(6) 对齐。
    private Instant nowMicros() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
