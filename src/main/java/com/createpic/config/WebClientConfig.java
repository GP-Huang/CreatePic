package com.createpic.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfig {

    @Bean
    public WebClient.Builder webClientBuilder() {
        return WebClient.builder()
                .defaultHeader(HttpHeaders.USER_AGENT, "CreatePic/0.1")
                // 放大内存缓冲，容纳返回的图片数据
                .codecs(c -> c.defaultCodecs().maxInMemorySize(50 * 1024 * 1024));
    }
}
