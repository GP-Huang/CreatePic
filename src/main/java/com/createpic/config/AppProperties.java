package com.createpic.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 读取 application.yml 中 app.* 配置
 */
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String workDir = "./data";
    private Map<String, ProviderConfig> providers = new HashMap<>();

    public String getWorkDir() {
        return workDir;
    }

    public void setWorkDir(String workDir) {
        this.workDir = workDir;
    }

    public Map<String, ProviderConfig> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, ProviderConfig> providers) {
        this.providers = providers;
    }

    /** 单个 AI 提供方配置 */
    public static class ProviderConfig {
        private boolean enabled = false;
        private String apiKey = "";
        private String baseUrl = "";
        private String model = "";
        private String translateModel = ""; // 仅 analyze 用：翻译用非推理模型，避免 reasoning_content 干扰
        private boolean disableThinking = false; // 仅 analyze 用：禁用推理，保证 content 直接输出
        private String type = ""; // ark / tongyi / qianfan

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getTranslateModel() {
            return translateModel;
        }

        public void setTranslateModel(String translateModel) {
            this.translateModel = translateModel;
        }

        public boolean isDisableThinking() {
            return disableThinking;
        }

        public void setDisableThinking(boolean disableThinking) {
            this.disableThinking = disableThinking;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }
    }
}
