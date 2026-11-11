package com.shangcheng.fsg.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.shangcheng.fsg.model.FsgCaptcha;
import com.shangcheng.fsg.store.FsgSessionStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * fsg 登录业务：
 * 1. fetchCaptcha() 从上游取验证码，记住 uuid，把图片给人工识别；
 * 2. login(code) 用配置的子账号 + 主账号ID + 密码 + 人工验证码登录，保存 token。
 * 子账号登录需要主账号ID（rid），与 DXT 不同。
 */
@Service
public class FsgAuthService {

    private static final Logger log = LogManager.getLogger(FsgAuthService.class);

    private final FsgClient client;
    private final FsgSessionStore sessionStore;
    private final String username;
    private final String password;
    private final String rid;

    /** 当前验证码对应的 uuid（人工识别期间保持有效，登录成功后作废） */
    private volatile String captchaUuid;

    public FsgAuthService(FsgClient client,
                          FsgSessionStore sessionStore,
                          @Value("${fsg.username:}") String username,
                          @Value("${fsg.password:}") String password,
                          @Value("${fsg.rid:}") String rid) {
        this.client = client;
        this.sessionStore = sessionStore;
        this.username = username;
        this.password = password;
        this.rid = rid;
    }

    public FsgCaptcha fetchCaptcha() {
        JsonNode root = client.getCaptcha();
        String uuid = root.path("uuid").asText();
        String img = root.path("img").asText();
        if (uuid.isBlank() || img.isBlank()) {
            throw new IllegalArgumentException("获取验证码失败：上游未返回 uuid 或图片");
        }
        this.captchaUuid = uuid;
        return new FsgCaptcha(uuid, toDataUri(img));
    }

    public Map<String, Object> login(String code) {
        if (captchaUuid == null || captchaUuid.isBlank()) {
            throw new IllegalArgumentException("请先获取验证码");
        }
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("请输入验证码");
        }
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("未配置fsg账号/密码（fsg.username / fsg.password）");
        }
        if (rid == null || rid.isBlank()) {
            throw new IllegalArgumentException("未配置fsg主账号ID（fsg.rid），子账号登录需要主账号ID");
        }

        String uuid = captchaUuid;
        JsonNode root = client.login(username.trim(), password, code.trim(), uuid, rid.trim());
        String token = root.path("token").asText();
        if (token.isBlank()) {
            throw new IllegalArgumentException("登录失败：上游未返回 token");
        }

        sessionStore.save(token);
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

    public Map<String, Object> searchItems(String keyword, String brandId, String categoryId,
                                           String sort, int current, int size) {
        String token = requireToken();
        JsonNode root = client.searchItems(token, keyword, brandId, categoryId, sort, current, size);

        List<Map<String, Object>> items = new ArrayList<>();
        JsonNode rows = root.path("rows");
        if (rows.isArray()) {
            for (JsonNode rec : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("shopName", rec.path("shopName").asText(""));
                double comm = rec.path("productCommission").asDouble(0);
                m.put("commissionRate", comm);
                // productUrl 是口令，"--" 表示失效/无链接
                String url = rec.path("productUrl").asText("");
                m.put("shareLink", "--".equals(url) ? "" : url);
                m.put("expireTime", trimSeconds(rec.path("createdTime").asText("")));
                items.add(m);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", root.path("total").asInt(0));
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

    /** 当前登录 token（无登录返回 null，供报单等服务复用） */
    public String currentToken() {
        return sessionStore.getToken();
    }

    /** 刷新店铺口令：按关键词搜索，返回候选 [{shopName, shareLink, expireTime}] */
    public List<Map<String, String>> refreshCandidates(String keyword) {
        String token = requireToken();
        JsonNode root = client.searchItems(token, keyword, null, null, "C", 1, 50);
        List<Map<String, String>> list = new ArrayList<>();
        JsonNode rows = root.path("rows");
        if (rows.isArray()) {
            for (JsonNode rec : rows) {
                Map<String, String> m = new LinkedHashMap<>();
                m.put("shopName", rec.path("shopName").asText(""));
                String url = rec.path("productUrl").asText("");
                m.put("shareLink", "--".equals(url) ? "" : url);
                m.put("expireTime", trimSeconds(rec.path("createdTime").asText("")));
                list.add(m);
            }
        }
        return list;
    }

    private static String trimSeconds(String t) {
        if (t == null) {
            return "";
        }
        t = t.trim();
        return t.length() > 16 ? t.substring(0, 16) : t;
    }

    /** 上游验证码 img 是纯 base64（无前缀），按内容嗅探补全 data URI */
    private static String toDataUri(String img) {
        if (img == null) return "";
        if (img.startsWith("data:")) return img;
        if (img.startsWith("/9j/")) return "data:image/jpeg;base64," + img;
        if (img.startsWith("R0lGOD")) return "data:image/gif;base64," + img;
        return "data:image/png;base64," + img;
    }
}
