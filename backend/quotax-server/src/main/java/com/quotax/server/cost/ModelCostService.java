package com.quotax.server.cost;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.DeepSeekConstants;
import com.quotax.common.GatewayConstants;
import com.quotax.common.ModelCostConstants;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.CostQueryDTO;
import com.quotax.pojo.dto.EstimatedUsageDTO;
import com.quotax.pojo.dto.ModelPriceDTO;
import com.quotax.pojo.dto.ModelRatesDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.ProviderTraceDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.pojo.entity.ModelCostEntity;
import com.quotax.pojo.entity.ModelPriceEntity;
import com.quotax.pojo.vo.CostReportVO;
import com.quotax.pojo.vo.ModelCostVO;
import com.quotax.pojo.vo.ModelPriceVO;
import com.quotax.server.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelCostService {
    private static final Logger log = LoggerFactory.getLogger(ModelCostService.class);
    private final ModelCostMapper mapper;
    private final Clock clock;

    // 注入价格与计量存储及业务时钟。
    ModelCostService(ModelCostMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    // 在回执事务内记录证据，价格查询或估算异常时仍允许内部结算。
    public void record(GatewayCallEntity call, ProviderResultDTO result) {
        if (!GatewayConstants.DEEPSEEK_PROVIDER.equals(call.providerType()) || result.trace() == null) {
            return;
        }
        ProviderTraceDTO trace = result.trace();
        ModelCostEntity cost = null;
        try {
            cost = estimate(call, trace, result.receipt());
        } catch (RuntimeException failure) {
            log.warn("Model cost unavailable requestId={} error={}", call.requestId(), failure.getClass().getSimpleName());
        }
        if (cost == null) {
            cost = new ModelCostEntity(call.requestId(), trace.cacheHit(), trace.cacheMiss(), trace.generatedAt(),
                    null, null, null, null, null, null, null);
        }
        try {
            mapper.save(cost);
        } catch (RuntimeException failure) {
            log.warn("Model cost write failed requestId={} error={}", call.requestId(), failure.getClass().getSimpleName());
        }
    }

    // 按上游生成时间匹配时段，缺失时以请求发起时间估算；仅对可信且完整的用量计价。
    private ModelCostEntity estimate(GatewayCallEntity call, ProviderTraceDTO trace, ReceiptDTO receipt) {
        Long hit = trace.cacheHit();
        Long miss = trace.cacheMiss();
        if (receipt.outcome() != ReceiptDTO.Outcome.SUCCESS || hit == null || miss == null || hit < 0 || miss < 0
                || receipt.inputTokens() == null || receipt.inputTokens() <= 0 || receipt.inputTokens() - hit != miss
                || receipt.outputTokens() == null || receipt.outputTokens() <= 0
                || !matchesModel(call.modelName(), trace.model())) {
            return null;
        }

        var time = (trace.generatedAt() == null ? call.createdAt() : trace.generatedAt()).atZone(QuotaConstants.BOOKING_ZONE);
        var rates = rates(call.modelName(), time);
        if (rates == null) {
            return null;
        }
        BigDecimal amount = amount(rates, hit, miss, receipt.outputTokens());
        return new ModelCostEntity(call.requestId(), hit, miss, trace.generatedAt(), rates.version(),
                rates.period(), rates.hit(), rates.miss(), rates.output(), rates.source(), amount);
    }

    // 提交前假设输入均未命中缓存、输出达到上限；报价不可用时不影响点数试算。
    public String previewCny(String model, EstimatedUsageDTO usage) {
        try {
            var rates = rates(model, clock.instant().atZone(QuotaConstants.BOOKING_ZONE));
            return rates == null ? null : amount(rates, 0, usage.inputTokens(), usage.maxOutputTokens())
                    .stripTrailingZeros().toPlainString();
        } catch (RuntimeException failure) {
            log.warn("Model price preview unavailable error={}", failure.getClass().getSimpleName());
            return null;
        }
    }

    // 试算与回执估算使用同一套版本和上海分时价格。
    private ModelRatesDTO rates(String model, ZonedDateTime time) {
        String period = period(time);
        if (period == null) {
            return null;
        }
        ModelPriceEntity price = mapper.activePrice(model, time.toLocalDate());
        if (price == null) {
            return null;
        }
        boolean peak = ModelCostConstants.PEAK.equals(period);
        return new ModelRatesDTO(price.effectiveDate(), period, peak ? price.peakHit() : price.offHit(),
                peak ? price.peakMiss() : price.offMiss(), peak ? price.peakOutput() : price.offOutput(), price.source());
    }

    // 合计三项用量后按每百万 Token 的人民币单价换算，不提前舍入。
    private static BigDecimal amount(ModelRatesDTO rates, long hit, long miss, long output) {
        return rates.hit().multiply(BigDecimal.valueOf(hit))
                .add(rates.miss().multiply(BigDecimal.valueOf(miss)))
                .add(rates.output().multiply(BigDecimal.valueOf(output))).movePointLeft(6);
    }

    // 仅允许请求模型或已知对应的实际版本，避免跨模型套价。
    private static boolean matchesModel(String requested, String actual) {
        if (requested == null || actual == null) {
            return false;
        }
        return requested.equals(actual)
                || (DeepSeekConstants.DEFAULT_MODEL.equals(requested) && "DeepSeek-V4.1-Flash-1214".equalsIgnoreCase(actual))
                || ("deepseek-v4-pro".equals(requested) && "DeepSeek-V4-Pro-0813".equalsIgnoreCase(actual));
    }

    // 高峰区间左闭右开，未维护节假日的年份不猜测工作日高峰价格。
    static String period(ZonedDateTime time) {
        int hour = time.getHour();
        if (time.getDayOfWeek().getValue() > 5 || hour < 9 || hour >= 18 || (hour >= 12 && hour < 14)
                || ModelCostConstants.HOLIDAYS.contains(time.toLocalDate())) {
            return ModelCostConstants.OFF_PEAK;
        }
        return time.getYear() <= ModelCostConstants.LAST_CALENDAR_YEAR ? ModelCostConstants.PEAK : null;
    }

    // 以同一只读快照返回上海调用日的全量汇总及指定页明细。
    @Transactional(readOnly = true)
    public CostReportVO report(LocalDate date, String appId, String modelName, int page) {
        if (page < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "页码无效");
        }
        var query = costQuery(date, date, appId, modelName, (page - 1L) * ModelCostConstants.PAGE_SIZE);
        return new CostReportVO(mapper.summary(query), mapper.records(query, ModelCostConstants.PAGE_SIZE),
                ModelCostConstants.PAGE_SIZE);
    }

    // 统一每日明细与趋势使用的上海调用日边界和应用、模型筛选条件。
    static CostQueryDTO costQuery(LocalDate start, LocalDate end, String appId, String modelName, long offset) {
        if (start.getYear() < 1970 || end.getYear() > 2038 || start.isAfter(end)
                || ChronoUnit.DAYS.between(start, end) >= ModelCostConstants.ANALYSIS_MAX_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST,
                    "请在 1970 至 2038 年内选择连续 1 至 " + ModelCostConstants.ANALYSIS_MAX_DAYS + " 天");
        }
        return new CostQueryDTO(start.atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant(),
                end.plusDays(1).atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant(),
                appId == null || appId.isBlank() ? null : appId,
                modelName == null || modelName.isBlank() ? null : modelName, offset);
    }

    // 只为真实模型调用批量读取成本快照。
    public Map<String, ModelCostVO> costs(List<GatewayCallEntity> calls) {
        var ids = calls.stream().filter(call -> GatewayConstants.DEEPSEEK_PROVIDER.equals(call.providerType()))
                .map(GatewayCallEntity::requestId).toList();
        return ids.isEmpty() ? Map.of() : mapper.byIds(ids).stream()
                .collect(Collectors.toMap(ModelCostVO::requestId, Function.identity()));
    }

    // 以十进制字符串返回价格版本，避免金额经过浮点转换。
    public List<ModelPriceVO> prices() {
        return mapper.prices().stream().map(price -> new ModelPriceVO(price.modelName(), price.effectiveDate(),
                price.offHit().toPlainString(), price.offMiss().toPlainString(), price.offOutput().toPlainString(),
                price.peakHit().toPlainString(), price.peakMiss().toPlainString(), price.peakOutput().toPlainString(),
                price.source())).toList();
    }

    // 运营只能追加未来的价格版本，同模型同日并发提交只允许一次。
    public void add(ModelPriceDTO price) {
        if (!DeepSeekConstants.MODELS.contains(price.modelName())
                || !price.effectiveDate().isAfter(LocalDate.now(clock))
                || price.effectiveDate().getYear() > 2038) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "请选用支持的模型和未来生效日期（最晚 2038 年）");
        }
        try {
            mapper.add(price);
        } catch (DuplicateKeyException conflict) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.MODEL_PRICE_CONFLICT, "该模型在这个日期已有价格版本");
        }
    }
}
