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
 * 独立页面的入口密码（环境变量 XGCP_PASSWORD，无默认值），与管理员口令（room.admin-key）无关：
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

    public XgcpAuthController(@Value("${xgcp.password:}") String password) {
        this.password = password;
        if (password == null || password.isBlank()) {
            log.warn("未配置选品后台口令（环境变量 XGCP_PASSWORD 为空）：/xgcp.html 登录将全部拒绝");
        }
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
        if (password == null || password.isBlank()) {
            // 只写日志，不对前端暴露「未配置」这类内部状态
            log.warn("选品后台登录被拒：未配置口令（环境变量 XGCP_PASSWORD 为空）；本次输入=[{}]",
                    pwd == null ? "<null>" : pwd);
            m.put("error", "密码错误");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(m);
        }
        if (pwd == null || !pwd.equals(password)) {
            // 排查用：把（错误的）输入原样记下来，方便看出是拼错 / 多了空格 / 大小写
            log.warn("选品后台登录失败：输入口令=[{}]（长度={}，期望长度={}）",
                    pwd == null ? "<null>" : pwd, pwd == null ? 0 : pwd.length(), password.length());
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
