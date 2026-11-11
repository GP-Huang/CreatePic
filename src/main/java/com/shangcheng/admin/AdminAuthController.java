package com.shangcheng.admin;

import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理员验证：用 room.admin-key 口令登录，登录成功后写入 HttpSession，
 * 之后访问 shangcheng 相关内容（/shangcheng/** 页面、/api/dxt/** 接口）都需要此会话。
 */
@RestController
@RequestMapping("/api/admin")
public class AdminAuthController {

    public static final String SESSION_ATTR = "hgp_admin";

    private final String adminKey;

    public AdminAuthController(@Value("${room.admin-key:hgp123456}") String adminKey) {
        this.adminKey = adminKey;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody(required = false) Map<String, String> body, HttpSession session) {
        String key = body == null ? null : body.get("key");
        if (adminKey == null || adminKey.isEmpty() || !adminKey.equals(key)) {
            throw new IllegalArgumentException("口令错误");
        }
        session.setAttribute(SESSION_ATTR, Boolean.TRUE);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    @GetMapping("/status")
    public Map<String, Object> status(HttpSession session) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("admin", isAdmin(session));
        return m;
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpSession session) {
        session.invalidate();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    public static boolean isAdmin(HttpSession session) {
        return session != null && Boolean.TRUE.equals(session.getAttribute(SESSION_ATTR));
    }
}
