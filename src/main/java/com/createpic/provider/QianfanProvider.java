package com.createpic.provider;

import com.createpic.config.AppProperties.ProviderConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.Map;

/**
 * 文心一格（百度智能云）
 * 流程：API_KEY:SECRET_KEY 换 access_token -> POST /rest/2.0/image-generation/v1/txt2img
 *
 * 配置时 api-key 填 "你的API_KEY:你的SECRET_KEY"（冒号分隔）。
 * 注意：各平台 API 字段可能随官方更新，如有出入以官方文档为准，改本类即可。
 */
public class QianfanProvider extends AbstractImageProvider {

    private static final String OAUTH_URL = "https://aip.baidubce.com/oauth/2.0/token";

    public QianfanProvider(String name, ProviderConfig cfg, String apiKey, WebClient.Builder wb) {
        super(name, cfg, apiKey, wb);
    }

    @Override
    public Mono<byte[]> generate(String prompt, byte[] refImage, String refMime) {
        return fetchToken().flatMap(token -> {
            Map<String, Object> body = new HashMap<>();
            body.put("text", prompt);
            body.put("size", "1024x1024");
            body.put("n", 1);

            return client.post()
                    .uri("/rest/2.0/image-generation/v1/txt2img?access_token=" + token)
                    .header("Content-Type", "application/json")
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .flatMap(resp -> {
                        JsonNode data = resp.path("data");
                        if (data.isArray() && data.size() > 0) {
                            String b64 = data.get(0).path("b64_image").asText(null);
                            if (b64 != null && !b64.isBlank()) {
                                return decodeBase64(b64);
                            }
                            String url = data.get(0).path("url").asText(null);
                            if (url != null && !url.isBlank()) {
                                return client.get().uri(url).retrieve().bodyToMono(byte[].class);
                            }
                        }
                        return Mono.error(new RuntimeException(name + ": 无图片数据: " + resp));
                    });
        });
    }

    private Mono<String> fetchToken() {
        String[] ks = apiKey.split(":", 2);
        if (ks.length != 2) {
            return Mono.error(new RuntimeException(name + ": 请在 api-key 配置 API_KEY:SECRET_KEY 格式"));
        }
        return client.post()
                .uri(OAUTH_URL + "?grant_type=client_credentials&client_id=" + ks[0]
                        + "&client_secret=" + ks[1])
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(r -> r.path("access_token").asText());
    }
}
