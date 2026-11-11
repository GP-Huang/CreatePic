package com.shangcheng.dxt.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * dxt登录会话存储：token / refreshToken 持久化到 ./data/shangcheng/dxt/session.json，
 * 供后续拉取数据接口复用登录态。
 */
@Component
public class DxtSessionStore {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path dir;
    private final File sessionFile;

    private String token;
    private String refreshToken;

    public DxtSessionStore(@Value("${dxt.work-dir:./data/shangcheng/dxt}") String workDir) {
        this.dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.sessionFile = dir.resolve("session.json").toFile();
    }

    @PostConstruct
    public void init() throws Exception {
        Files.createDirectories(dir);
        if (sessionFile.exists()) {
            JsonNode root = mapper.readTree(sessionFile);
            token = root.path("token").asText(null);
            refreshToken = root.path("refreshToken").asText(null);
        }
    }

    public synchronized String getToken() {
        return token;
    }

    public synchronized String getRefreshToken() {
        return refreshToken;
    }

    public synchronized boolean isLoggedIn() {
        return token != null && !token.isBlank();
    }

    public synchronized void save(String token, String refreshToken) {
        this.token = token;
        this.refreshToken = refreshToken;
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("token", token);
            m.put("refreshToken", refreshToken);
            m.put("savedAt", System.currentTimeMillis());
            mapper.writerWithDefaultPrettyPrinter().writeValue(sessionFile, m);
        } catch (Exception e) {
            throw new RuntimeException("保存dxt登录会话失败: " + e.getMessage(), e);
        }
    }
}
