package com.shangcheng.admin;

import jakarta.servlet.http.HttpSession;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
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

    private static final Logger log = LogManager.getLogger(AdminAuthController.class);

    public static final String SESSION_ATTR = "hgp_admin";

    private final String adminKey;

    public AdminAuthController(@Value("${room.admin-key:}") String adminKey) {
        this.adminKey = adminKey;
        if (adminKey == null || adminKey.isBlank()) {
            log.warn("未配置管理员口令（环境变量 ROOM_ADMIN_KEY 为空）：房间管理 / 商城管理登录将全部拒绝");
        }
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody(required = false) Map<String, String> body, HttpSession session) {
        String key = body == null ? null : body.get("key");
        if (adminKey == null || adminKey.isBlank()) {
            // 只写日志，不对前端暴露「未配置」这类内部状态
            log.warn("管理员登录被拒：未配置口令（环境变量 ROOM_ADMIN_KEY 为空）；本次输入=[{}]",
                    key == null ? "<null>" : key);
            throw new IllegalArgumentException("口令错误");
        }
        if (!adminKey.equals(key)) {
            // 排查用：把（错误的）输入原样记下来，方便看出是拼错 / 多了空格 / 大小写
            log.warn("管理员登录失败：输入口令=[{}]（长度={}，期望长度={}{}）",
                    key == null ? "<null>" : key,
                    key == null ? 0 : key.length(),
                    adminKey.length(),
                    key == null ? "" : (key.equals(key.trim()) ? "" : "，首尾有空白"));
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
