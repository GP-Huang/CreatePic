package com.shangcheng.bps.store;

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
 * BPS 登录会话存储：auth(token) / userId 持久化到 ./data/shangcheng/bps/session.json，
 * 重启后无需重新登录（token 失效时由 BpsAuthService 自动重登）。
 */
@Component
public class BpsSessionStore {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path dir;
    private final File sessionFile;

    private String token;
    private String userId;

    public BpsSessionStore(@Value("${bps.work-dir:./data/shangcheng/bps}") String workDir) {
        this.dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.sessionFile = dir.resolve("session.json").toFile();
    }

    @PostConstruct
    public void init() throws Exception {
        Files.createDirectories(dir);
        if (sessionFile.exists()) {
            JsonNode root = mapper.readTree(sessionFile);
            token = root.path("token").asText(null);
            userId = root.path("userId").asText(null);
        }
    }

    public synchronized String getToken() {
        return token;
    }

    public synchronized String getUserId() {
        return userId;
    }

    public synchronized boolean isLoggedIn() {
        return token != null && !token.isBlank();
    }

    public synchronized void save(String token, String userId) {
        this.token = token;
        this.userId = userId;
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("token", token);
            m.put("userId", userId);
            m.put("savedAt", System.currentTimeMillis());
            mapper.writerWithDefaultPrettyPrinter().writeValue(sessionFile, m);
        } catch (Exception e) {
            throw new RuntimeException("保存BPS登录会话失败: " + e.getMessage(), e);
        }
    }
}
