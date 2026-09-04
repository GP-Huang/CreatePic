package com.createpic.provider;

import com.createpic.config.AppProperties;
import com.createpic.config.AppProperties.ProviderConfig;
import com.createpic.service.ApiConfigService;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.ArrayList;
import java.util.List;

/**
 * 按 application.yml 的模型配置 + apis.json 里启用的 key，收集可用的生图提供方
 * 规则：一个模型只能启用一个 API（由 ApiConfigService 保证）
 */
@Component
public class ProviderFactory {

    private final AppProperties props;
    private final ApiConfigService apiConfigService;
    private final WebClient.Builder wb;

    public ProviderFactory(AppProperties props, ApiConfigService apiConfigService, WebClient.Builder wb) {
        this.props = props;
        this.apiConfigService = apiConfigService;
        this.wb = wb;
    }

    public List<ImageProvider> activeProviders() {
        List<ImageProvider> list = new ArrayList<>();
        props.getProviders().forEach((name, cfg) -> {
            if (!cfg.isEnabled()) {
                return;
            }
            // key 从 apis.json 读取（启用中的那个）
            String key = apiConfigService.getEnabledKey("generate", name);
            if (key == null || key.isBlank()) {
                return;
            }
            ImageProvider p = switch (cfg.getType().toLowerCase()) {
                case "ark" -> new ArkProvider(name, cfg, key, wb);
                case "tongyi" -> new TongyiProvider(name, cfg, key, wb);
                case "qianfan" -> new QianfanProvider(name, cfg, key, wb);
                default -> null;
            };
            if (p != null) {
                list.add(p);
            }
        });
        return list;
    }
}
