package com.xgcp;

import jakarta.servlet.http.HttpSession;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 选品后台（/xgcp.html）口令验证。
 *
 * 独立页面的入口密码（默认 654321），与管理员口令（room.admin-key）无关：
 *  - 通过后 Session 记一个 XGCP_OK，仅放行「BPS 商城」与「地址库」；
 *  - 「地址库」接口仍复用 /api/addresses，由 AddressController 认这个 Session。
 */
@RestController
@RequestMapping("/api/xgcp")
public class XgcpAuthController {

    private static final Logger log = LogManager.getLogger(XgcpAuthController.class);

    /** Session 里标记「已通过选品后台口令」的属性名 */
    public static final String SESSION_KEY = "XGCP_OK";

    private final String password;

    public XgcpAuthController(@Value("${xgcp.password:654321}") String password) {
        this.password = password;
    }

    /** 是否已通过选品后台口令（供 AdminAuthFilter / AddressController 复用） */
    public static boolean allowed(HttpSession session) {
        return session != null && Boolean.TRUE.equals(session.getAttribute(SESSION_KEY));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) Map<String, String> body,
                                                     HttpSession session) {
        String pwd = body == null ? null : body.get("password");
        Map<String, Object> m = new LinkedHashMap<>();
        if (pwd == null || !pwd.equals(password)) {
            m.put("error", "密码错误");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(m);
        }
        session.setAttribute(SESSION_KEY, Boolean.TRUE);
        log.info("选品后台登陆通过");
        m.put("ok", true);
        return ResponseEntity.ok(m);
    }

    @GetMapping("/status")
    public Map<String, Object> status(HttpSession session) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", allowed(session));
        return m;
    }

    /** 退出（清掉标记） */
    @PostMapping("/logout")
    public Map<String, Object> logout(HttpSession session) {
        if (session != null) {
            session.removeAttribute(SESSION_KEY);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }
}
