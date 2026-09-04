package com.createpic.provider;

import com.createpic.config.AppProperties.ProviderConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 通义万相（阿里 DashScope）
 * 流程：提交任务(X-DashScope-Async) -> 轮询 /api/v1/tasks/{id} -> 下载结果图片
 *
 * 注意：各平台 API 字段可能随官方更新，如有出入以官方文档为准，改本类即可。
 */
public class TongyiProvider extends AbstractImageProvider {

    public TongyiProvider(String name, ProviderConfig cfg, String apiKey, WebClient.Builder wb) {
        super(name, cfg, apiKey, wb);
    }

    @Override
    public Mono<byte[]> generate(String prompt, byte[] refImage, String refMime) {
        String path = (refImage != null)
                ? "/api/v1/services/aigc/image2image/image-synthesis"
                : "/api/v1/services/aigc/text2image/image-synthesis";

        Map<String, Object> input = new HashMap<>();
        input.put("prompt", prompt);
        if (refImage != null) {
            input.put("base_image_url", "data:" + refMime + ";base64," + encodeBase64(refImage));
        }
        Map<String, Object> params = new HashMap<>();
        params.put("n", 1);
        params.put("size", "1024*1024");

        Map<String, Object> body = new HashMap<>();
        body.put("model", cfg.getModel());
        body.put("input", input);
        body.put("parameters", params);

        return client.post()
                .uri(path)
                .header("Authorization", "Bearer " + apiKey)
                .header("X-DashScope-Async", "enable")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(resp -> resp.path("output").path("task_id").asText())
                .flatMap(this::pollTask);
    }

    private Mono<byte[]> pollTask(String taskId) {
        return client.get()
                .uri("/api/v1/tasks/{taskId}", taskId)
                .header("Authorization", "Bearer " + apiKey)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .flatMap(resp -> {
                    String status = resp.path("output").path("task_status").asText();
                    if ("SUCCEEDED".equalsIgnoreCase(status)) {
                        String url = resp.path("output").path("results").get(0).path("url").asText();
                        return client.get().uri(url).retrieve().bodyToMono(byte[].class);
                    } else if ("FAILED".equalsIgnoreCase(status)) {
                        return Mono.error(new RuntimeException(name + ": 任务失败: " + resp));
                    } else {
                        // 未完成，等 3 秒再查
                        return Mono.delay(Duration.ofSeconds(3))
                                .then(Mono.defer(() -> pollTask(taskId)));
                    }
                });
    }
}
