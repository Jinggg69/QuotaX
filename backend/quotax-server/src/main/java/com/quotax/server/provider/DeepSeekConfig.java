package com.quotax.server.provider;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

import com.quotax.common.DeepSeekConstants;
import com.quotax.common.GatewayConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "quotax.provider.type", havingValue = GatewayConstants.DEEPSEEK_PROVIDER)
class DeepSeekConfig {
    // 校验运行参数并固定目标地址，整次请求必须在网关滞留扫描之前结束。
    @Bean
    DeepSeekProviderGateway deepSeekProviderGateway(
            @Value("${quotax.provider.deepseek.api-key:}") String key,
            @Value("${quotax.provider.deepseek.model:deepseek-flash}") String model,
            @Value("${quotax.provider.deepseek.connect-timeout:5s}") Duration connectTimeout,
            @Value("${quotax.provider.deepseek.request-timeout:45s}") Duration requestTimeout) {
        if (key.isBlank() || !key.matches("[!-~]+")) {
            throw new IllegalArgumentException("DeepSeek 模式需要配置有效的 DEEPSEEK_API_KEY");
        }
        if (!DeepSeekConstants.MODELS.contains(model)) {
            throw new IllegalArgumentException("不支持的 DEEPSEEK_MODEL");
        }
        if (connectTimeout.toMillis() < 1 || connectTimeout.compareTo(requestTimeout) > 0
                || requestTimeout.compareTo(Duration.ofSeconds(GatewayConstants.DISPATCH_STALE_SECONDS)) >= 0) {
            throw new IllegalArgumentException("连接超时必须为正且不超过总超时，总超时必须小于派发滞留期限");
        }
        HttpClient client = HttpClient.newBuilder().connectTimeout(connectTimeout)
                .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();
        return new DeepSeekProviderGateway(client, URI.create(DeepSeekConstants.CHAT_ENDPOINT), key, model, requestTimeout);
    }
}
