package com.quotax.server.message;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.dto.RetryMessageDTO;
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

    // 返回当前范围的消息和失败总数，关闭外发后仍可查看历史。
    @Transactional(readOnly = true)
    public MessagePageVO list(Status status, String appId, int page) {
        if (page < 1) throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "页码无效");
        if (appId != null) identity.requireApp(appId);
        long failed = mapper.count(Status.FAILED, appId);
        long total = status == Status.FAILED ? failed : mapper.count(status, appId);
        return new MessagePageVO(enabled, enabled ? transport : null, MAX_ATTEMPTS, total, failed, page, PAGE_SIZE,
                mapper.list(status, appId, PAGE_SIZE, (page - 1L) * PAGE_SIZE));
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
