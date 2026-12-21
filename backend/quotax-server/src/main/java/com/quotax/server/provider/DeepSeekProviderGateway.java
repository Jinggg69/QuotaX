package com.quotax.server.provider;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.quotax.common.GatewayConstants;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.dto.EstimatedUsageDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.dto.ProviderTraceDTO;
import com.quotax.pojo.dto.ReceiptDTO;
import com.quotax.pojo.dto.ValidatedCallDTO;
import com.quotax.pojo.vo.DeepSeekResponseVO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

final class DeepSeekProviderGateway implements ProviderGateway, AutoCloseable {
    private static final JsonMapper JSON = new JsonMapper();
    private final HttpClient client;
    private final URI endpoint;
    private final String key;
    private final String model;
    private final Duration timeout;

    // 复用专属客户端，生产地址只由服务端配置类指定。
    DeepSeekProviderGateway(HttpClient client, URI endpoint, String key, String model, Duration timeout) {
        this.client = client;
        this.endpoint = endpoint;
        this.key = key;
        this.model = model;
        this.timeout = timeout;
    }

    // 标识真实供应商。
    @Override
    public String providerType() {
        return GatewayConstants.DEEPSEEK_PROVIDER;
    }

    // 返回派发时请求的模型名称。
    @Override
    public String modelName() {
        return model;
    }

    // 从实际请求模板提取摘要和分类的输入估算及输出上限，分类仍按次预占。
    @Override
    public EstimatedUsageDTO estimateUsage(ValidatedCallDTO call) {
        var request = DeepSeekProtocol.request(model, call);
        return new EstimatedUsageDTO(DeepSeekProtocol.estimateInputTokens(request), request.maxTokens());
    }

    // 本地派发编号不能查询远端生成结果，禁止用再次生成代替回执查询。
    @Override
    public Optional<ReceiptDTO> findReceipt(String providerRequestId) {
        return Optional.empty();
    }

    // 单次派发非流式请求，网络或回执异常时保留冻结并返回脱敏原因。
    @Override
    public ProviderResultDTO invokeWithResult(String id, String route, ParametersDTO parameters,
                                               DemoCallDTO.Scenario scenario) {
        if (scenario != null) {
            throw new IllegalArgumentException("真实模型不接受演示场景");
        }
        long start = System.nanoTime();
        try {
            byte[] payload = JSON.writeValueAsBytes(DeepSeekProtocol.request(model, route, parameters));
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
            HttpResponse<byte[]> response = send(request);
            if (response.statusCode() != HttpStatus.OK.value()) {
                return rejected(id, response.statusCode(), start);
            }
            DeepSeekResponseVO body = DeepSeekProtocol.parse(response.body());
            try {
                ProviderResultDTO result = DeepSeekProtocol.toResult(id, route, body);
                return new ProviderResultDTO(result.receipt(), result.result(), null, trace(start, body));
            } catch (IllegalArgumentException invalid) {
                return pending(id, "DeepSeek 回执异常，需核验用量和完成状态", start, body);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return pending(id, "DeepSeek 调用中断，需人工核验", start, null);
        } catch (TimeoutException timeoutError) {
            return pending(id, "DeepSeek 调用超时，需人工核验", start, null);
        } catch (ExecutionException failure) {
            String error = failure.getCause() instanceof HttpTimeoutException ? "超时" : "连接异常";
            return pending(id, "DeepSeek 调用" + error + "，需人工核验", start, null);
        } catch (IOException malformed) {
            return pending(id, "DeepSeek 报文解析失败，需人工核验", start, null);
        }
    }

    // 覆盖响应体接收阶段的总时限，防止上游保活使请求长时间占用线程。
    private HttpResponse<byte[]> send(HttpRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            if (!pending.isDone()) {
                pending.cancel(true);
            }
        }
    }

    // 明确拒绝按免费失败处理，区分供应商账户问题与本地额度不足，其他故障交由人工核验。
    private static ProviderResultDTO rejected(String id, int status, long start) {
        HttpStatus code = HttpStatus.resolve(status);
        if (code == HttpStatus.BAD_REQUEST || code == HttpStatus.UNAUTHORIZED || code == HttpStatus.PAYMENT_REQUIRED
                || code == HttpStatus.UNPROCESSABLE_ENTITY || code == HttpStatus.TOO_MANY_REQUESTS) {
            String reason = code == HttpStatus.PAYMENT_REQUIRED
                    ? "DeepSeek 拒绝请求（HTTP 402），请检查供应商账户余额。"
                    : "DeepSeek 拒绝请求（HTTP " + status + "）";
            return new ProviderResultDTO(new ReceiptDTO(id, ReceiptDTO.Outcome.FREE_FAILURE, null, null),
                    null, reason, trace(start, null));
        }
        return pending(id, "DeepSeek 调用结果不明（HTTP " + status + "），需人工核验", start, null);
    }

    // 保留异常回复的非负用量供核对，禁止自动将其作为收费凭证。
    private static ProviderResultDTO pending(String id, String reason, long start, DeepSeekResponseVO body) {
        var usage = body == null ? null : body.usage();
        Long input = usage == null ? null : usage.promptTokens();
        Long output = usage == null ? null : usage.completionTokens();
        return new ProviderResultDTO(new ReceiptDTO(id, ReceiptDTO.Outcome.PROCESSING,
                input != null && input >= 0 ? input : null, output != null && output >= 0 ? output : null),
                null, reason, trace(start, body));
    }

    // 保留脱敏标识、缓存明细与可存入 MySQL 时间戳的上游生成时间。
    private static ProviderTraceDTO trace(long start, DeepSeekResponseVO body) {
        String finish = body != null && body.choices() != null && !body.choices().isEmpty()
                && body.choices().getFirst() != null ? body.choices().getFirst().finishReason() : null;
        var usage = body == null ? null : body.usage();
        Long created = body == null ? null : DeepSeekProtocol.optionalCount(body.created());
        return new ProviderTraceDTO(body == null ? null : identifier(body.id()),
                body == null ? null : identifier(body.model()), identifier(finish),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                usage == null ? null : DeepSeekProtocol.optionalCount(usage.cacheHit()),
                usage == null ? null : DeepSeekProtocol.optionalCount(usage.cacheMiss()),
                created != null && created > 0 && created <= Integer.MAX_VALUE ? Instant.ofEpochSecond(created) : null);
    }

    // 限制外部标识的长度和字符范围。
    private static String identifier(String value) {
        return value != null && value.matches("[a-zA-Z0-9._:/-]{1,128}") ? value : null;
    }

    // 释放应用关闭时的 HTTP 客户端资源。
    @Override
    public void close() {
        client.close();
    }
}
