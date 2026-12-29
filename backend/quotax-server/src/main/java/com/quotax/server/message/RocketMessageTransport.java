package com.quotax.server.message;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.MessageConstants;
import com.quotax.common.MessageConstants.Status;
import com.quotax.pojo.dto.MessageReferenceDTO;
import com.quotax.pojo.entity.MessageClaimEntity;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class RocketMessageTransport implements MessageTransport, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(RocketMessageTransport.class);
    private final ClientServiceProvider provider;
    private final ClientConfiguration config;
    private final String topic;
    private final String group;
    private final MessageConsumer consumer;
    private final MessageMapper mapper;
    private final MessageQueue queue;
    private final ObjectMapper json;
    private Producer producer;
    private PushConsumer subscriber;
    private long nextConnect = System.nanoTime();
    private boolean closed;

    // 初始化传输层，消息正文只携带定位本地任务所需的两个编号。
    RocketMessageTransport(ClientServiceProvider provider, ClientConfiguration config, String topic, String group,
                           MessageConsumer consumer, MessageMapper mapper, MessageQueue queue, ObjectMapper json) {
        this.provider = provider;
        this.config = config;
        this.topic = topic;
        this.group = group;
        this.consumer = consumer;
        this.mapper = mapper;
        this.queue = queue;
        this.json = json;
    }

    // 先订阅再发布，初始连接失败时保留待投递任务，不阻塞管理台或消耗重试次数。
    @Override
    public synchronized boolean ready() {
        if (closed) return false;
        if (producer != null) return true;
        if (System.nanoTime() - nextConnect < 0) return false;
        try {
            if (subscriber == null) {
                subscriber = provider.newPushConsumerBuilder().setClientConfiguration(config).setConsumerGroup(group)
                        .setSubscriptionExpressions(Map.of(topic, FilterExpression.SUB_ALL))
                        .setConsumptionThreadCount(4).setMessageListener(this::receive).build();
            }
            producer = provider.newProducerBuilder().setClientConfiguration(config)
                    .setTopics(topic).setMaxAttempts(1).build();
            return true;
        } catch (ClientException | RuntimeException e) {
            nextConnect = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            log.warn("RocketMQ connection failed error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    // 发布后仅更新仍在等待发布回执的任务，消费已开始时忽略迟到的回执。
    @Override
    public void publish(MessageClaimEntity claim) {
        try {
            var ref = new MessageReferenceDTO(UUID.fromString(claim.id()), UUID.fromString(claim.claimId()));
            var message = provider.newMessageBuilder().setTopic(topic).setKeys(claim.id())
                    .setBody(json.writeValueAsBytes(ref)).build();
            producer.send(message);
        } catch (ClientException | JsonProcessingException | RuntimeException e) {
            queue.fail(claim, Status.PUBLISHING, "PUBLISH_ERROR");
            return;
        }
        mapper.published(claim, MessageConstants.LEASE_SECONDS);
    }

    // 无效或重复消息直接确认，数据库异常交还队列，渠道失败由事务消息表统一退避。
    ConsumeResult receive(MessageView message) {
        var body = message.getBody().asReadOnlyBuffer();
        if (!topic.equals(message.getTopic()) || body.remaining() > 256) return ConsumeResult.SUCCESS;
        var bytes = new byte[body.remaining()];
        body.get(bytes);
        try {
            var ref = json.readValue(bytes, MessageReferenceDTO.class);
            if (ref != null && ref.id() != null && ref.claimId() != null) {
                consumer.consume(ref.id().toString(), ref.claimId().toString());
            }
            return ConsumeResult.SUCCESS;
        } catch (IOException e) {
            log.warn("Invalid RocketMQ message reference");
            return ConsumeResult.SUCCESS;
        } catch (RuntimeException e) {
            log.warn("RocketMQ consumption failed error={}", e.getClass().getSimpleName());
            return ConsumeResult.FAILURE;
        }
    }

    // 停服时同时释放生产者和消费者，避免重新建立连接。
    @Override
    public synchronized void close() throws IOException {
        closed = true;
        try {
            if (producer != null) producer.close();
        } finally {
            if (subscriber != null) subscriber.close();
        }
    }
}
