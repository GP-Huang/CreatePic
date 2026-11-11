package com.shangcheng.dxt.service;

import com.shangcheng.dxt.model.DxtCaptcha;
import com.shangcheng.dxt.store.DxtSessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * dxt登录业务：
 * 1. fetchCaptcha() 从上游取验证码，记住 uuid，把图片给人工识别；
 * 2. login(code) 用配置的账号密码 + 人工输入的验证码 + uuid 调上游登录，并保存 token。
 */
@Service
public class DxtAuthService {

    private static final Logger log = LogManager.getLogger(DxtAuthService.class);

    private final DxtClient client;
    private final DxtSessionStore sessionStore;
    private final String username;
    private final String password;

    /** 当前验证码对应的 uuid（人工识别期间保持有效，登录成功后作废） */
    private volatile String captchaUuid;

    public DxtAuthService(DxtClient client,
                          DxtSessionStore sessionStore,
                          @Value("${dxt.username:}") String username,
                          @Value("${dxt.password:}") String password) {
        this.client = client;
        this.sessionStore = sessionStore;
        this.username = username;
        this.password = password;
    }

    public DxtCaptcha fetchCaptcha() {
        JsonNode data = client.getCaptcha();
        String uuid = data.path("uuid").asText();
        String img = data.path("img").asText();
        if (uuid.isBlank() || img.isBlank()) {
            throw new IllegalArgumentException("获取验证码失败：上游未返回 uuid 或图片");
        }
        this.captchaUuid = uuid;
        return new DxtCaptcha(uuid, img);
    }

    public Map<String, Object> login(String code) {
        if (captchaUuid == null || captchaUuid.isBlank()) {
            throw new IllegalArgumentException("请先获取验证码");
        }
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("请输入验证码");
        }
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("未配置dxt账号/密码（dxt.username / dxt.password）");
        }

        String uuid = captchaUuid;
        JsonNode data = client.login(username.trim(), password, code.trim(), uuid);
        String token = data.path("token").asText();
        String refreshToken = data.path("refreshToken").asText();
        if (token.isBlank()) {
            throw new IllegalArgumentException("登录失败：上游未返回 token");
        }

        sessionStore.save(token, refreshToken);
        captchaUuid = null; // 验证码一次性，用完作废

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        return result;
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean loggedIn = false;
        String token = sessionStore.getToken();
        if (token != null && !token.isBlank()) {
            try {
                client.getUserInfo(token);
                loggedIn = true;
            } catch (Exception e) {
                log.warn("登录态已失效：{}", e.getMessage());
            }
        }
        m.put("loggedIn", loggedIn);
        return m;
    }

    public Map<String, Object> searchItems(String keyword, String categoryId, String brandId,
                                           String sort, int current, int size, String favorite) {
        String token = requireToken();
        JsonNode data = client.searchItems(token, keyword, categoryId, brandId, sort, current, size, favorite);

        List<Map<String, Object>> items = new ArrayList<>();
        JsonNode records = data.path("records");
        if (records.isArray()) {
            for (JsonNode rec : records) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("shopName", rec.path("shopName").asText(""));
                m.put("commissionRate", rec.path("commissionRate").asDouble(0));
                m.put("shareLink", rec.path("shareLink").asText(""));
                m.put("expireTime", formatDxtExpire(rec.path("expireTime")));
                items.add(m);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", data.path("total").asInt(0));
        result.put("items", items);
        return result;
    }

    private String requireToken() {
        String token = sessionStore.getToken();
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("请先登录");
        }
        return token;
    }

    /** 刷新店铺口令：按关键词搜索，返回候选 [{shopName, shareLink, expireTime, productId}] */
    public List<Map<String, String>> refreshCandidates(String keyword) {
        String token = requireToken();
        JsonNode data = client.searchItems(token, keyword, null, null, "commission", 1, 50, null);
        List<Map<String, String>> list = new ArrayList<>();
        JsonNode records = data.path("records");
        if (records.isArray()) {
            for (JsonNode rec : records) {
                Map<String, String> m = new LinkedHashMap<>();
                m.put("shopName", rec.path("shopName").asText(""));
                m.put("shareLink", rec.path("shareLink").asText(""));
                m.put("expireTime", formatDxtExpire(rec.path("expireTime")));
                m.put("productId", rec.path("id").asText(""));
                list.add(m);
            }
        }
        return list;
    }

    /** dxt 失效时间形如 [2026,10,28,15,4,5] -> "2026-10-28 15:04" */
    private static String formatDxtExpire(JsonNode arr) {
        if (arr == null || !arr.isArray() || arr.size() < 5) {
            return "";
        }
        return String.format("%04d-%02d-%02d %02d:%02d",
                arr.get(0).asInt(), arr.get(1).asInt(), arr.get(2).asInt(),
                arr.get(3).asInt(), arr.get(4).asInt());
    }

    public String currentToken() {
        return sessionStore.getToken();
    }
}
