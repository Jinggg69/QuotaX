package com.quotax.server.message;

import java.time.Duration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.StaticSessionCredentialsProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "quotax.messages.enabled", havingValue = "true")
class MessageTransportConfig {
    // 默认由独立的后台线程直接消费，无需启动消息中间件。
    @Bean
    @ConditionalOnProperty(name = "quotax.messages.transport", havingValue = "local", matchIfMissing = true)
    MessageTransport localTransport(MessageConsumer consumer) {
        return claim -> consumer.consume(claim.id(), claim.claimId());
    }

    // 校验代理、主题和鉴权配置，实际连接由后台线程建立。
    @Bean
    @ConditionalOnProperty(name = "quotax.messages.transport", havingValue = "rocketmq")
    RocketMessageTransport rocketTransport(MessageConsumer consumer, MessageMapper mapper, MessageQueue queue,
            ObjectMapper json, @Value("${quotax.messages.rocketmq.endpoints:}") String endpoints,
            @Value("${quotax.messages.rocketmq.topic}") String topic,
            @Value("${quotax.messages.rocketmq.group}") String group,
            @Value("${quotax.messages.rocketmq.ssl:true}") boolean ssl,
            @Value("${quotax.messages.rocketmq.access-key:}") String accessKey,
            @Value("${quotax.messages.rocketmq.secret-key:}") String secretKey) {
        if (endpoints.isBlank() || topic.isBlank() || group.isBlank()) {
            throw new IllegalArgumentException("请配置 RocketMQ 代理地址、主题和消费组");
        }
        if (accessKey.isBlank() != secretKey.isBlank()) {
            throw new IllegalArgumentException("RocketMQ 访问密钥和密钥密码必须同时配置");
        }
        var config = ClientConfiguration.newBuilder().setEndpoints(endpoints).enableSsl(ssl)
                .setRequestTimeout(Duration.ofSeconds(5)).setMaxStartupAttempts(1);
        if (!accessKey.isBlank()) {
            config.setCredentialProvider(new StaticSessionCredentialsProvider(accessKey, secretKey));
        }
        return new RocketMessageTransport(ClientServiceProvider.loadService(), config.build(), topic, group,
                consumer, mapper, queue, json);
    }
}
