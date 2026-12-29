package com.quotax.server.message;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.CostAlertMessageDTO;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import static com.quotax.common.MessageConstants.WEBHOOK_TIMEOUT;

@Component
@ConditionalOnProperty(name = "quotax.messages.enabled", havingValue = "true")
class MessageWebhook {
    private final URI endpoint;
    private final String token;
    private final ObjectMapper json;
    private final HttpClient client;

    // 固定使用部署方配置的接收端，不跟随重定向或接受消息中的地址。
    MessageWebhook(@Value("${quotax.messages.webhook-url:}") String url,
                   @Value("${quotax.messages.webhook-token:}") String token, ObjectMapper json) {
        this.endpoint = endpoint(url);
        if (!token.matches("[!-~]*")) throw new IllegalArgumentException("消息接收端令牌格式错误");
        this.token = token;
        this.json = json;
        this.client = HttpClient.newBuilder().connectTimeout(WEBHOOK_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    // 仅本机回环地址可用明文 HTTP，错误信息不回显可能含密钥的地址。
    private static URI endpoint(String url) {
        try {
            URI uri = URI.create(url);
            boolean loopback = "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
            if (uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                    && (loopback || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getPort() != 0 && uri.getPort() <= 65535) return uri;
        } catch (IllegalArgumentException ignored) {
            // URI 原始异常包含配置值，统一改用脱敏提示。
        }
        throw new IllegalArgumentException("请配置有效的 HTTPS 消息接收地址，本机测试可用 http://127.0.0.1");
    }

    // 重试沿用同一幂等键，丢弃响应正文，限制包含响应体在内的总等待时间。
    int send(CostAlertMessageDTO payload)
            throws JsonProcessingException, ExecutionException, InterruptedException, TimeoutException {
        var builder = HttpRequest.newBuilder(endpoint).timeout(WEBHOOK_TIMEOUT)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header("Idempotency-Key", payload.id());
        if (!token.isEmpty()) builder.header(HttpHeaders.AUTHORIZATION, SecurityConstants.BEARER_PREFIX + token);
        var request = builder.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
        var response = client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        try {
            return response.get(WEBHOOK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).statusCode();
        } finally {
            if (!response.isDone()) response.cancel(true);
        }
    }

    // 应用退出时回收通知连接。
    @PreDestroy
    void close() {
        client.shutdownNow();
    }
}
