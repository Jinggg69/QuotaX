package com.quotax.server.message;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.quotax.common.MessageConstants;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "quotax.messages.enabled", havingValue = "true")
class MessageWorker {
    private static final Logger log = LoggerFactory.getLogger(MessageWorker.class);
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("message-worker").daemon().factory());
    private final MessageQueue queue;
    private final MessageTransport transport;

    // 每个实例独立领取消息，按配置选择本地或队列传输。
    MessageWorker(MessageQueue queue, MessageTransport transport) {
        this.queue = queue;
        this.transport = transport;
    }

    // 启动后持续检查积压消息，批次间留出数据库空闲时间。
    @PostConstruct
    void start() {
        worker.scheduleWithFixedDelay(this::dispatch, 0, 2, TimeUnit.SECONDS);
    }

    // 传输通道就绪后逐条领取并派发，避免排在批尾的任务提前超时。
    void dispatch() {
        try {
            if (!transport.ready()) return;
            for (int i = 0; i < MessageConstants.BATCH_SIZE && !Thread.currentThread().isInterrupted(); i++) {
                var claim = queue.claim();
                if (claim == null) return;
                transport.publish(claim);
            }
        } catch (RuntimeException e) {
            log.warn("Message dispatch interrupted error={}", e.getClass().getSimpleName());
        }
    }

    // 停止领取新任务，未完成的消息到期后可被其他实例回收。
    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
