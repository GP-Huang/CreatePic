package com.createpic.provider;

import com.createpic.config.AppProperties.ProviderConfig;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.Base64;

/**
 * 各提供方的公共逻辑：base64 编解码、WebClient 初始化
 */
public abstract class AbstractImageProvider implements ImageProvider {

    protected final String name;
    protected final ProviderConfig cfg;
    protected final String apiKey;
    protected final WebClient client;

    protected AbstractImageProvider(String name, ProviderConfig cfg, String apiKey, WebClient.Builder wb) {
        this.name = name;
        this.cfg = cfg;
        this.apiKey = apiKey;
        this.client = wb.baseUrl(cfg.getBaseUrl()).build();
    }

    @Override
    public String name() {
        return name;
    }

    protected static String encodeBase64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    protected Mono<byte[]> decodeBase64(String b64) {
        return Mono.fromSupplier(() -> Base64.getDecoder().decode(b64));
    }
}
