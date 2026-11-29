package com.lcms.controller;

import com.lcms.service.RebillService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员改单（删除 + 重新报单）。所有写操作返回 {ok, data} / {ok:false, msg}。
 */
@RestController
public class RebillController {

    private static final Logger log = LogManager.getLogger(RebillController.class);

    private final RebillService service;
    private final WebClient.Builder webClientBuilder;

    public RebillController(RebillService service, WebClient.Builder webClientBuilder) {
        this.service = service;
        this.webClientBuilder = webClientBuilder;
    }

    /** 验证码链接转发（与取号页同一个逻辑，供管理员在后台直接获取验证码） */
    @GetMapping("/api/lcms/rebill/verify-link")
    public Map<String, Object> verifyLink(@RequestParam("url") String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return Resp.err("仅支持 http/https 链接");
        }
        try {
            // toEntity 才能拿到 Content-Type，用来判断返回的是网页还是纯文本
            org.springframework.http.ResponseEntity<String> resp = webClientBuilder.build().get().uri(url)
                    .retrieve()
                    .toEntity(String.class)
                    .block();
            String body = resp == null || resp.getBody() == null ? "" : resp.getBody();
            if (body.length() > 1_500_000) {          // 超大页面截断
                body = body.substring(0, 1_500_000);
            }
            String ct = resp == null ? "" : String.valueOf(resp.getHeaders().getContentType()).toLowerCase();
            String head = body.trim().toLowerCase();
            boolean isHtml = ct.contains("html") || head.startsWith("<!doctype") || head.startsWith("<html");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", resp == null ? 200 : resp.getStatusCode().value());
            m.put("isHtml", isHtml);
            m.put("body", body);
            return Resp.ok(m);
        } catch (Exception e) {
            log.warn("后台验证码链接请求失败 url={}: {}", url, e.getMessage());
            return Resp.err("请求失败：" + e.getMessage());
        }
    }

    /** 按账号编号 / 手机号 / 抖音号 / 使用人 查账号 */
    @GetMapping("/api/lcms/rebill/find")
    public Map<String, Object> find(@RequestParam(value = "q", required = false) String q) {
        try {
            return Resp.ok(service.findAccounts(q == null ? "" : q));
        } catch (Exception e) {
            log.warn("改单查询账号失败：{}", e.getMessage());
            return Resp.err("查询失败：" + e.getMessage());
        }
    }

    /** 账号详情 + 已提交订单 + 报单记录 */
    @GetMapping("/api/lcms/rebill/detail")
    public Map<String, Object> detail(@RequestParam("accountId") Long accountId) {
        try {
            return Resp.ok(service.detail(accountId));
        } catch (Exception e) {
            return Resp.err(e.getMessage());
        }
    }

    /** 开始改单：备份 + 删除该账号订单 */
    @PostMapping("/api/lcms/rebill/start")
    public Map<String, Object> start(@RequestBody Map<String, Object> body) {
        Long accountId = toLong(body == null ? null : body.get("accountId"));
        if (accountId == null) {
            return Resp.err("缺少 accountId");
        }
        try {
            return Resp.ok(service.start(accountId));
        } catch (Exception e) {
            log.warn("改单开始失败：{}", e.getMessage());
            return Resp.err(e.getMessage());
        }
    }

    /** 本次改单被删掉的订单（「＋ 用原订单填入」用；原状态 / 产品 / 地址 / 下单时间） */
    @GetMapping("/api/lcms/rebill/backup-orders")
    public Map<String, Object> backupOrders(@RequestParam("accountId") Long accountId) {
        try {
            return Resp.ok(service.backupOrders(accountId));
        } catch (Exception e) {
            return Resp.err(e.getMessage());
        }
    }

    /** 报单预查 */
    @PostMapping("/api/lcms/rebill/preview")
    public Map<String, Object> preview(@RequestBody Map<String, Object> body) {
        Object no = body == null ? null : body.get("orderNo");
        try {
            return Resp.ok(service.preview(no == null ? null : no.toString()));
        } catch (Exception e) {
            return Resp.err(e.getMessage());
        }
    }

    /** 提交新报单 */
    @SuppressWarnings("unchecked")
    @PostMapping("/api/lcms/rebill/save")
    public Map<String, Object> save(@RequestBody Map<String, Object> body) {
        Long accountId = toLong(body == null ? null : body.get("accountId"));
        if (accountId == null) {
            return Resp.err("缺少 accountId");
        }
        Object payer = body.get("payer");
        Object orders = body.get("orders");
        try {
            return Resp.ok(service.save(accountId, payer == null ? "default" : payer.toString(),
                    orders instanceof List ? (List<Map<String, Object>>) orders : null));
        } catch (Exception e) {
            log.warn("改单保存失败：accountId={} {}", accountId, e.getMessage());
            return Resp.err(e.getMessage());
        }
    }

    /** 撤销（还原备份） */
    @PostMapping("/api/lcms/rebill/cancel")
    public Map<String, Object> cancel(@RequestBody Map<String, Object> body) {
        Long accountId = toLong(body == null ? null : body.get("accountId"));
        if (accountId == null) {
            return Resp.err("缺少 accountId");
        }
        try {
            return Resp.ok(service.cancel(accountId));
        } catch (Exception e) {
            return Resp.err(e.getMessage());
        }
    }

    /** 心跳续期 */
    @PostMapping("/api/lcms/rebill/ping")
    public Map<String, Object> ping(@RequestBody Map<String, Object> body) {
        Long accountId = toLong(body == null ? null : body.get("accountId"));
        if (accountId == null) {
            return Resp.err("缺少 accountId");
        }
        try {
            return Resp.ok(service.ping(accountId));
        } catch (Exception e) {
            return Resp.err(e.getMessage());
        }
    }

    private static Long toLong(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(v.toString().trim());
        } catch (Exception e) {
            return null;
        }
    }
}
