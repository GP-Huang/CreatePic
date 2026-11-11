package com.shangcheng.zds.store;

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
 * zds登录会话存储：token 持久化到 ./data/shangcheng/zds/session.json，
 * 供后续拉取数据接口复用登录态。
 */
@Component
public class ZdsSessionStore {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path dir;
    private final File sessionFile;

    private String token;

    public ZdsSessionStore(@Value("${zds.work-dir:./data/shangcheng/zds}") String workDir) {
        this.dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.sessionFile = dir.resolve("session.json").toFile();
    }

    @PostConstruct
    public void init() throws Exception {
        Files.createDirectories(dir);
        if (sessionFile.exists()) {
            JsonNode root = mapper.readTree(sessionFile);
            token = root.path("token").asText(null);
        }
    }

    public synchronized String getToken() {
        return token;
    }

    public synchronized boolean isLoggedIn() {
        return token != null && !token.isBlank();
    }

    public synchronized void save(String token) {
        this.token = token;
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("token", token);
            m.put("savedAt", System.currentTimeMillis());
            mapper.writerWithDefaultPrettyPrinter().writeValue(sessionFile, m);
        } catch (Exception e) {
            throw new RuntimeException("保存zds登录会话失败: " + e.getMessage(), e);
        }
    }
}
