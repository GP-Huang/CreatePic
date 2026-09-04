package com.createpic.service;

import com.createpic.config.AppProperties;
import com.createpic.model.ApiConfig;
import com.createpic.model.ApiStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * API 配置管理：增删改查 + 启用/停用，持久化到 {work-dir}/apis.json
 * 规则：一个模型(provider)只能启用一个 API
 */
@Service
public class ApiConfigService {

    private final Path file;
    private final ObjectMapper mapper = new ObjectMapper();

    public ApiConfigService(AppProperties props) {
        this.file = Path.of(props.getWorkDir(), "apis.json");
    }

    private synchronized ApiStore load() {
        try {
            if (!Files.exists(file)) {
                return new ApiStore();
            }
            return mapper.readValue(file.toFile(), ApiStore.class);
        } catch (IOException e) {
            throw new RuntimeException("读取 API 配置失败: " + e.getMessage(), e);
        }
    }

    private synchronized void save(ApiStore store) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            mapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), store);
        } catch (IOException e) {
            throw new RuntimeException("保存 API 配置失败: " + e.getMessage(), e);
        }
    }

    /** 列表返回时脱敏：key 只显示 **** + 后4位 */
    public List<ApiConfig> list() {
        List<ApiConfig> copy = new ArrayList<>();
        for (ApiConfig a : load().getApis()) {
            ApiConfig m = new ApiConfig();
            m.setId(a.getId());
            m.setName(a.getName());
            m.setType(a.getType());
            m.setProvider(a.getProvider());
            m.setEnabled(a.isEnabled());
            m.setApiKey(mask(a.getApiKey()));
            copy.add(m);
        }
        return copy;
    }

    public ApiConfig add(ApiConfig c) {
        ApiStore store = load();
        c.setId(UUID.randomUUID().toString());
        if (c.isEnabled()) {
            disableSameGroup(store, c.getType(), c.getProvider(), null);
        }
        store.getApis().add(c);
        save(store);
        return c;
    }

    public ApiConfig update(String id, ApiConfig c) {
        ApiStore store = load();
        for (ApiConfig a : store.getApis()) {
            if (a.getId().equals(id)) {
                a.setName(c.getName());
                // 掩码(****)说明没改 key，保留原值；填了有效新 key 才覆盖
                if (c.getApiKey() != null && !c.getApiKey().isBlank()
                        && !c.getApiKey().startsWith("****")) {
                    a.setApiKey(c.getApiKey());
                }
                a.setType(c.getType());
                a.setProvider(c.getProvider());
                save(store);
                return a;
            }
        }
        throw new RuntimeException("API 不存在: " + id);
    }

    public void delete(String id) {
        ApiStore store = load();
        store.getApis().removeIf(a -> a.getId().equals(id));
        save(store);
    }

    public ApiConfig setEnabled(String id, boolean enabled) {
        ApiStore store = load();
        for (ApiConfig a : store.getApis()) {
            if (a.getId().equals(id)) {
                a.setEnabled(enabled);
                if (enabled) {
                    disableSameGroup(store, a.getType(), a.getProvider(), id);
                }
                save(store);
                return a;
            }
        }
        throw new RuntimeException("API 不存在: " + id);
    }

    /** 取某 type+provider 下启用的 key（用于生图时读取） */
    public String getEnabledKey(String type, String provider) {
        return load().getApis().stream()
                .filter(ApiConfig::isEnabled)
                .filter(a -> a.getType().equals(type))
                .filter(a -> a.getProvider().equals(provider))
                .findFirst()
                .map(ApiConfig::getApiKey)
                .orElse(null);
    }

    /** 一个模型只能启用一个：同组其它全部停用（exceptId 除外） */
    private void disableSameGroup(ApiStore store, String type, String provider, String exceptId) {
        store.getApis().forEach(a -> {
            if (!a.getId().equals(exceptId)
                    && a.getType().equals(type)
                    && a.getProvider().equals(provider)
                    && a.isEnabled()) {
                a.setEnabled(false);
            }
        });
    }

    private static String mask(String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        if (key.length() <= 4) {
            return "****";
        }
        return "****" + key.substring(key.length() - 4);
    }
}
