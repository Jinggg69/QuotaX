package com.quotax.server.message;

import java.nio.ByteBuffer;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.dto.MessageReferenceDTO;
import com.quotax.pojo.entity.MessageClaimEntity;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RocketMessageTransportTest {
    private final MessageQueue queue = mock(MessageQueue.class);
    private final MessageMapper mapper = mock(MessageMapper.class);
    private final MessageConsumer consumer = mock(MessageConsumer.class);
    private final ClientServiceProvider provider = mock(ClientServiceProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private final RocketMessageTransport rocket = new RocketMessageTransport(provider, mock(ClientConfiguration.class),
            "topic", "group", consumer, mapper, queue, json);

    // 构造 SDK 返回的只读消息正文。
    private MessageView message(byte[] bytes) {
        var message = mock(MessageView.class);
        when(message.getTopic()).thenReturn("topic");
        when(message.getBody()).thenReturn(ByteBuffer.wrap(bytes).asReadOnlyBuffer());
        return message;
    }

    // 初始连接失败时后台线程不抢占任务，也不会在短时间内反复连接。
    @Test
    void unavailableBroker() {
        when(provider.newPushConsumerBuilder()).thenThrow(new IllegalStateException());
        var worker = new MessageWorker(queue, rocket);
        worker.dispatch();
        worker.dispatch();
        verify(provider).newPushConsumerBuilder();
        verifyNoInteractions(queue, consumer);
    }

    // 发布阶段出错时只允许回退仍在发布的同一次任务。
    @Test
    void publishFailure() {
        when(provider.newMessageBuilder()).thenThrow(new IllegalStateException());
        var claim = new MessageClaimEntity(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 1);
        rocket.publish(claim);
        verify(queue).fail(claim, Status.PUBLISHING, "PUBLISH_ERROR");
        verifyNoInteractions(mapper);
    }

    // 畸形消息不会调用外部服务，消费事务异常则交由队列重投。
    @Test
    void acknowledgeOnlyAfterConsumption() throws Exception {
        assertThat(rocket.receive(message(new byte[257]))).isEqualTo(ConsumeResult.SUCCESS);
        assertThat(rocket.receive(message(new byte[]{1}))).isEqualTo(ConsumeResult.SUCCESS);
        verifyNoInteractions(consumer);
        var ref = new MessageReferenceDTO(UUID.randomUUID(), UUID.randomUUID());
        var valid = message(json.writeValueAsBytes(ref));
        doThrow(new IllegalStateException()).doNothing().when(consumer)
                .consume(ref.id().toString(), ref.claimId().toString());
        assertThat(rocket.receive(valid)).isEqualTo(ConsumeResult.FAILURE);
        assertThat(rocket.receive(valid)).isEqualTo(ConsumeResult.SUCCESS);
    }
}
