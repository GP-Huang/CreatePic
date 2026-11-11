package com.lcms.controller;

import com.lcms.service.OrderAppendService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 账号页「新增订单（补单）」接口：只追加新增订单，不动任何既有订单与账号数据。
 * 所有写操作返回 {ok, data} / {ok:false, msg}。
 */
@RestController
public class OrderAppendController {

    private static final Logger log = LogManager.getLogger(OrderAppendController.class);

    private final OrderAppendService service;

    public OrderAppendController(OrderAppendService service) {
        this.service = service;
    }

    /** 账号现有订单（只读）+ 状态统计 + 默认下单员 + 人员列表 */
    @GetMapping("/api/lcms/order/append/hint")
    public Map<String, Object> hint(@RequestParam("accountId") Long accountId) {
        try {
            return Resp.ok(service.hint(accountId));
        } catch (Exception e) {
            log.warn("补单-hint 失败：accountId={} {}", accountId, e.getMessage());
            return Resp.err(e.getMessage());
        }
    }

    /** 单号预查（不落库）：body {accountId, orderNo} */
    @PostMapping("/api/lcms/order/append/preview")
    public Map<String, Object> preview(@RequestBody Map<String, Object> body) {
        Long accountId = toLong(body == null ? null : body.get("accountId"));
        Object no = body == null ? null : body.get("orderNo");
        try {
            return Resp.ok(service.preview(accountId, no == null ? null : no.toString()));
        } catch (Exception e) {
            log.warn("补单-预查失败：accountId={} orderNo={} {}", accountId, no, e.getMessage());
            return Resp.err(e.getMessage());
        }
    }

    /** 追加保存：body {accountId, follower, payer, orders:[{orderNo,status,product}]} */
    @SuppressWarnings("unchecked")
    @PostMapping("/api/lcms/order/append/save")
    public Map<String, Object> save(@RequestBody Map<String, Object> body) {
        Long accountId = toLong(body == null ? null : body.get("accountId"));
        Object follower = body == null ? null : body.get("follower");
        Object payer = body == null ? null : body.get("payer");
        Object orders = body == null ? null : body.get("orders");
        try {
            return Resp.ok(service.append(accountId,
                    follower == null ? null : follower.toString(),
                    payer == null ? null : payer.toString(),
                    orders instanceof List ? (List<Map<String, Object>>) orders : null));
        } catch (Exception e) {
            log.warn("补单-保存失败：accountId={} {}", accountId, e.getMessage());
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
