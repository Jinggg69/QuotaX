package com.quotax.server.message;

import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.quotax.common.MessageConstants.Status;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "quotax.messages.enabled", havingValue = "true")
class MessageConsumer {
    private final MessageQueue queue;
    private final MessageMapper mapper;
    private final MessageWebhook webhook;

    // 组装幂等消费、预警快照查询和外部通知服务。
    MessageConsumer(MessageQueue queue, MessageMapper mapper, MessageWebhook webhook) {
        this.queue = queue;
        this.mapper = mapper;
        this.webhook = webhook;
    }

    // 仅消费当前有效的领取凭据，网络失败交由消息表重试，不触发站内已读或处置。
    void consume(String id, String claimId) {
        var claim = queue.begin(id, claimId);
        if (claim == null) return;
        var payload = mapper.payload(claim);
        if (payload == null) {
            queue.fail(claim, Status.SENDING, "MISSING_EVENT");
            return;
        }
        int code;
        try {
            code = webhook.send(payload);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (TimeoutException e) {
            queue.fail(claim, Status.SENDING, "TIMEOUT");
            return;
        } catch (ExecutionException e) {
            queue.fail(claim, Status.SENDING, e.getCause() instanceof HttpTimeoutException ? "TIMEOUT" : "NETWORK");
            return;
        } catch (JsonProcessingException | RuntimeException e) {
            queue.fail(claim, Status.SENDING, "SEND_ERROR");
            return;
        }
        if (code >= 200 && code < 300) mapper.sent(claim);
        else queue.fail(claim, Status.SENDING, "HTTP_" + code);
    }
}
