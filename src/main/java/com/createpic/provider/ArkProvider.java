package com.createpic.provider;

import com.createpic.config.AppProperties.ProviderConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.Map;

/**
 * 字节系：即梦 / 豆包（火山方舟 Seedream）
 * POST {baseUrl}/api/v3/images/generations
 * Header: Authorization: Bearer {api-key}
 * Body: { model, prompt, size, response_format=b64_json, image(可选，图生图) }
 *
 * 注意：各平台 API 字段可能随官方更新，如有出入以官方文档为准，改本类即可。
 */
public class ArkProvider extends AbstractImageProvider {

    public ArkProvider(String name, ProviderConfig cfg, String apiKey, WebClient.Builder wb) {
        super(name, cfg, apiKey, wb);
    }

    @Override
    public Mono<byte[]> generate(String prompt, byte[] refImage, String refMime) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", cfg.getModel());
        body.put("prompt", prompt);
        body.put("size", "1024x1024");
        body.put("response_format", "b64_json");
        if (refImage != null) {
            body.put("image", "data:" + refMime + ";base64," + encodeBase64(refImage));
        }

        return client.post()
                .uri("/api/v3/images/generations")
                .header("Authorization", "Bearer " + apiKey)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .flatMap(resp -> {
                    JsonNode data = resp.path("data");
                    if (data.isArray() && data.size() > 0 && data.get(0).hasNonNull("b64_json")) {
                        return decodeBase64(data.get(0).path("b64_json").asText());
                    }
                    return Mono.error(new RuntimeException(name + ": 响应中没有图片数据: " + resp));
                });
    }
}
