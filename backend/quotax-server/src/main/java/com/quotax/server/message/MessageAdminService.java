package com.quotax.server.message;

import java.time.LocalDate;
import java.util.HashMap;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.MessageConstants.Status;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.RetryMessageDTO;
import com.quotax.pojo.vo.MessageDayVO;
import com.quotax.pojo.vo.MessageMonitorVO;
import com.quotax.pojo.vo.MessagePageVO;
import com.quotax.server.identity.IdentityService;
import com.quotax.server.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.quotax.common.MessageConstants.*;

@Service
class MessageAdminService {
    private final MessageAdminMapper mapper;
    private final IdentityService identity;
    private final boolean enabled;
    private final String transport;

    // 注入运营查询和开关配置，不依赖外部通道是否已连接。
    MessageAdminService(MessageAdminMapper mapper, IdentityService identity,
                        @Value("${quotax.messages.enabled:false}") boolean enabled,
                        @Value("${quotax.messages.transport:local}") String transport) {
        this.mapper = mapper;
        this.identity = identity;
        this.enabled = enabled;
        this.transport = transport;
    }

    // 工作台只查询全团队失败总数，不加载投递明细和趋势。
    public long failedCount() {
        return mapper.count(Status.FAILED, null, null);
    }

    // 同一快照读取全部积压和失败原因，按上海自然日补齐趋势中的空白日期。
    @Transactional(readOnly = true)
    public MessageMonitorVO monitor(String appId, int days) {
        if (days != WEEK_DAYS && days != MONTH_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "请选择近 7 天或 30 天");
        }
        if (appId != null) identity.requireApp(appId);
        var now = mapper.now();
        var today = now.atZone(QuotaConstants.BOOKING_ZONE).toLocalDate();
        var start = today.minusDays(days - 1L);
        var daily = new HashMap<LocalDate, MessageDayVO>();
        for (var day : mapper.daily(appId, start.atStartOfDay(QuotaConstants.BOOKING_ZONE).toInstant(), now)) {
            daily.put(day.date(), day);
        }
        var trend = start.datesUntil(today.plusDays(1))
                .map(date -> daily.getOrDefault(date, new MessageDayVO(date, 0, 0, 0))).toList();
        return new MessageMonitorVO(enabled, enabled ? transport : null, now, PENDING_GRACE_SECONDS,
                mapper.backlog(appId, now), mapper.failures(appId), trend);
    }

    // 超时筛选沿用监控口径，失败总数不受状态和超时筛选影响。
    @Transactional(readOnly = true)
    public MessagePageVO list(Status status, String appId, int page, boolean overdueOnly) {
        if (page < 1) throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "页码无效");
        if (appId != null) identity.requireApp(appId);
        var asOf = overdueOnly ? mapper.now() : null;
        long failed = mapper.count(Status.FAILED, appId, null);
        long total = status == Status.FAILED && !overdueOnly ? failed : mapper.count(status, appId, asOf);
        return new MessagePageVO(enabled, enabled ? transport : null, MAX_ATTEMPTS, total, failed, page, PAGE_SIZE,
                mapper.list(status, appId, asOf, PAGE_SIZE, (page - 1L) * PAGE_SIZE));
    }

    // 只重新排队当前失败轮次，不直接发送通知或修改站内预警。
    @Transactional
    public void retry(String id, RetryMessageDTO request, String operator) {
        if (!enabled) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.MESSAGES_DISABLED, "异步通知已关闭，暂不能重试");
        }
        if (mapper.retry(id, request.retryCount(), operator) == 1) return;
        if (!mapper.exists(id)) {
            throw new ApiException(HttpStatus.NOT_FOUND, ApiErrorCodes.MESSAGE_NOT_FOUND, "消息不存在");
        }
        throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.MESSAGE_RETRY_CONFLICT, "消息状态已变化，请刷新后重试");
    }
}
