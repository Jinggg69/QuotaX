package com.quotax.server.message;

import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.dto.CostAlertMessageDTO;
import com.quotax.pojo.entity.MessageClaimEntity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MessageWorkerTest {
    private final MessageQueue queue = mock(MessageQueue.class);
    private final MessageMapper mapper = mock(MessageMapper.class);
    private final MessageWebhook webhook = mock(MessageWebhook.class);
    private final MessageConsumer consumer = new MessageConsumer(queue, mapper, webhook);

    // 默认不创建投递线程和外部连接，避免未配置渠道的部署主动外发。
    @Test
    void disabledByDefault() {
        new ApplicationContextRunner().withUserConfiguration(MessageWorker.class, MessageConsumer.class,
                MessageWebhook.class).run(ctx -> assertThat(ctx).doesNotHaveBean(MessageWorker.class)
                .doesNotHaveBean(MessageConsumer.class).doesNotHaveBean(MessageWebhook.class));
    }

    // 拒绝不安全或无效的地址，异常不包含原始配置。
    @Test
    void rejectInvalidDestination() {
        for (String url : new String[]{"", "http://example.org/secret", "https://secret@example.org/a",
                "https://example.org/secret path", "file:///secret", "https://example.org:65536/secret"}) {
            assertThatThrownBy(() -> new MessageWebhook(url, "", new ObjectMapper()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret").hasNoCause();
        }
    }

    // 真实调度线程遇到临时数据库异常后仍能在下一轮继续工作。
    @Test
    void schedulerSurvivesFailure() {
        var mockConsumer = mock(MessageConsumer.class);
        when(queue.claim()).thenThrow(new IllegalStateException())
                .thenReturn(new MessageClaimEntity("id", "claim", 1)).thenReturn(null);
        var worker = new MessageWorker(queue, new MessageTransportConfig().localTransport(mockConsumer));
        try {
            worker.start();
            verify(mockConsumer, timeout(6000)).consume("id", "claim");
        } finally {
            worker.stop();
        }
    }

    // 接收端超时只记录固定错误码，仍由消息表调度重试。
    @Test
    void timeoutIsRetryable() throws Exception {
        var claim = new MessageClaimEntity("id", "claim", 2);
        var payload = mock(CostAlertMessageDTO.class);
        when(queue.begin("id", "claim")).thenReturn(claim);
        when(mapper.payload(claim)).thenReturn(payload);
        when(webhook.send(payload)).thenThrow(new TimeoutException("private"));
        consumer.consume("id", "claim");
        verify(queue).fail(claim, Status.SENDING, "TIMEOUT");
        verify(mapper, never()).sent(any());
    }
}
