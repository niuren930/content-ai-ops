package com.contentaiops.platform.infrastructure.ai;

import com.contentaiops.platform.application.port.out.file.EmbeddingModel;
import com.contentaiops.platform.domain.file.SemanticText;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 仅访问部署指定的本机向量端点。禁用时不建立连接，也不向浏览器公开模型参数。 */
@Component
public final class LocalEmbeddings implements EmbeddingModel {
    /** 四个 4096 维向量的完整协议响应最多 512 KiB。 */
    private static final int MAX_BYTES = 512 * 1024;
    /** 部署配置与代次。 */
    private final Settings settings;
    /** 本机推理地址，不允许请求方选择。 */
    private final String endpoint;
    /** 模型名必须唯一标识当前权重。 */
    private final String model;
    /** 每个输入对应的固定维度。 */
    private final int dimensions;
    /** 包括读完响应体的总时间上限。 */
    private final Duration timeout;
    /** 客户端禁用代理和跳转。 */
    private final HttpClient http;
    /** 按响应编号恢复顺序，拒绝重复字段和尾随内容。 */
    private final ObjectMapper json = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    /** 限制同一实例向量服务的在途请求。 */
    private final Semaphore slots = new Semaphore(2);
    /** 配置错误须在启用时暴露，禁用不要求安装引擎。 */
    public LocalEmbeddings(
            @Value("${content-ai-ops.embedding.enabled:false}") boolean enabled,
            @Value("${content-ai-ops.embedding.endpoint:}") String endpoint,
            @Value("${content-ai-ops.embedding.model:}") String model,
            @Value("${content-ai-ops.embedding.dimensions:1024}") int dimensions,
            @Value("${content-ai-ops.embedding.threshold:0.55}") double threshold,
            @Value("${content-ai-ops.embedding.timeout-seconds:30}") int seconds,
            @Value("${content-ai-ops.embedding.hourly-limit:300}") int limit) {
        if (dimensions < 1
                || dimensions > 4096
                || !(threshold > 0 && threshold <= 1)
                || seconds < 1
                || seconds > 120
                || limit < 1
                || limit > 10000) throw new IllegalArgumentException("请核对语义检索维度、阈值、时限和额度");
        if (enabled
                && (!endpoint.matches(
                                "http://(127[.]0[.]0[.]1|localhost|host[.]docker[.]internal):[0-9]{1,5}/v1/embeddings")
                        || URI.create(endpoint).getPort() < 1
                        || URI.create(endpoint).getPort() > 65535
                        || !model.matches("[a-zA-Z0-9_.:/-]{1,128}")))
            throw new IllegalArgumentException("请配置本机向量端点与模型名称");
        this.endpoint = endpoint;
        this.model = model;
        this.dimensions = dimensions;
        this.timeout = Duration.ofSeconds(seconds);
        this.settings = new Settings(
                enabled, enabled ? "semantic-v1|" + endpoint + "|" + model + "|" + dimensions : "", threshold, limit);
        this.http = enabled
                ? HttpClient.newBuilder()
                        .connectTimeout(timeout)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .proxy(HttpClient.Builder.NO_PROXY)
                        .build()
                : null;
    }
    /** 前后台共用同一模型与维度。 */
    @Override
    public Settings settings() {
        return settings;
    }
    /** 禁用、繁忙、协议错误或超时均不能生成可检索的假向量。 */
    @Override
    public List<float[]> encode(List<String> texts) {
        if (texts.isEmpty()
                || texts.size() > SemanticText.BATCH
                || texts.stream().anyMatch(s -> s.isBlank() || s.codePointCount(0, s.length()) > SemanticText.LENGTH))
            throw new IllegalArgumentException("向量输入超出片段边界");
        if (http == null || !slots.tryAcquire()) throw new IllegalStateException("向量引擎不可用");
        var task = new FutureTask<List<float[]>>(() -> request(texts));
        Thread.startVirtualThread(() -> {
            try {
                task.run();
            } finally {
                slots.release();
            }
        });
        try {
            return task.get(timeout.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("向量请求已中止");
        } catch (TimeoutException | ExecutionException ex) {
            throw new IllegalStateException("本机向量引擎未返回有效结果");
        } finally {
            task.cancel(true);
        }
    }
    /** 请求只含模型、格式与当前文本，不携带来源身份、账号或上一次问题。 */
    private List<float[]> request(List<String> texts) throws IOException, InterruptedException {
        var bytes = json.writeValueAsBytes(Map.of("model", model, "input", texts, "encoding_format", "float"));
        var request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var stream = response.body()) {
            if (response.statusCode() != 200) throw new IOException("向量请求失败");
            var body = stream.readNBytes(MAX_BYTES + 1);
            if (body.length > MAX_BYTES) throw new IOException("向量响应过大");
            return parse(body, texts.size());
        }
    }
    /** 一条输入必须恰好有一个相同模型和指定维度的数值向量。 */
    List<float[]> parse(byte[] bytes, int count) throws IOException {
        var root = json.readTree(bytes);
        var data = root.path("data");
        if (!model.equals(root.path("model").textValue()) || !data.isArray() || data.size() != count)
            throw new IOException("向量模型或数量不符");
        var result = new float[count][];
        for (var row : data) {
            int index = row.path("index").intValue();
            var values = row.path("embedding");
            if (!row.path("index").isInt()
                    || index < 0
                    || index >= count
                    || result[index] != null
                    || !values.isArray()
                    || values.size() != dimensions) throw new IOException("向量位置或长度不符");
            var vector = new float[dimensions];
            for (int i = 0; i < dimensions; i++) {
                if (!values.get(i).isNumber()) throw new IOException("向量含非数值");
                vector[i] = values.get(i).floatValue();
            }
            result[index] = SemanticText.normalize(vector, dimensions);
        }
        return List.of(result);
    }
}
