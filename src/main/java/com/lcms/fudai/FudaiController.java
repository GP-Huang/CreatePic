package com.lcms.fudai;

import com.lcms.controller.Resp;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.ModelAndView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 猛中福袋接口（房间版）：页面 / 显隐 / 下单地址 / 列表 / 保存。
 *
 * <p>页面 {@code /{room}/zzz/fudai.html}，房间开关 {@code showFudai}。
 */
@RestController
public class FudaiController {

    private static final Logger log = LogManager.getLogger(FudaiController.class);

    private final FudaiService service;
    private final RoomStore roomStore;

    public FudaiController(FudaiService service, RoomStore roomStore) {
        this.service = service;
        this.roomStore = roomStore;
    }

    // ==================== 页面 / 显隐 ====================

    @GetMapping("/{room}/zzz/fudai.html")
    public Object page(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/zzz/fudai.html");
    }

    /** 外层无房间概念，恒不可见；房间按 showFudai 开关 */
    @GetMapping("/api/zzz/fudai-enabled")
    public Map<String, Object> outerEnabled() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", false);
        return m;
    }

    @GetMapping("/{room}/api/zzz/fudai-enabled")
    public Object roomEnabled(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", roomStore.showFudai(room));
        return m;
    }

    // ==================== 业务 ====================

    /** 下单地址（福袋页当前待下单地址，刷新不变；保存后自动换新） */
    @GetMapping("/{room}/api/zzz/fudai/address")
    public Object address(@PathVariable String room) {
        return guard(room, () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("address", service.currentAddress(room));
            return Resp.ok(m);
        });
    }

    /**
     * 「随机地址」：从固定地址池 {@link FudaiRandomAddress} 随机取一条**原样返回**。
     * 独立逻辑：不读写数据库、不影响下单地址快照（{@code /address}）与订单已存地址。
     * 现取新池 {@link FudaiRandomAddress#randomShop()}（68 条真实门店）；旧池 {@code random()} 保留不调用。
     */
    @GetMapping("/{room}/api/zzz/fudai/random-address")
    public Object randomAddress(@PathVariable String room) {
        return guard(room, () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("address", FudaiRandomAddress.randomShop());
            m.put("count", FudaiRandomAddress.shopSize());
            return Resp.ok(m);
        });
    }

    /** 列表（id 倒序） */
    @GetMapping("/{room}/api/zzz/fudai/list")
    public Object list(@PathVariable String room) {
        return guard(room, () -> {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (FudaiOrder o : service.list()) {
                rows.add(toMap(o));
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("rows", rows);
            data.put("count", rows.size());
            data.put("products", FudaiService.PRODUCTS);
            return Resp.ok(data);
        });
    }

    /** 保存一单：body {phoneNo, orderNo, product, isRebate, force}；7 天内同手机先返回 needConfirm，force=true 表示确认继续 */
    @PostMapping("/{room}/api/zzz/fudai/save")
    public Object save(@PathVariable String room, @RequestBody(required = false) Map<String, Object> body) {
        return guard(room, () -> {
            Map<String, Object> r = service.save(
                    room,
                    str(body, "phoneNo"),
                    str(body, "orderNo"),
                    str(body, "product"),
                    toInt(body == null ? null : body.get("isRebate")),
                    toBool(body == null ? null : body.get("force")));
            if (Boolean.TRUE.equals(r.get("needConfirm"))) {
                // 不是失败，只是要下单员确认：原样返回给前端弹提示
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("ok", false);
                m.put("needConfirm", true);
                m.put("msg", r.get("msg"));
                m.put("lastOrderNo", r.get("lastOrderNo"));
                m.put("lastOrderTime", r.get("lastOrderTime"));
                return m;
            }
            return Resp.ok(r);
        });
    }

    /** 跟单：填快递单号 / 取件码，body {id, expressNo, pickupCode}（跟单保存时间后端自动写） */
    @PostMapping("/{room}/api/zzz/fudai/save-follow")
    public Object saveFollow(@PathVariable String room, @RequestBody(required = false) Map<String, Object> body) {
        return guard(room, () -> Resp.ok(service.saveFollow(
                toLong(body == null ? null : body.get("id")),
                str(body, "expressNo"),
                str(body, "pickupCode"))));
    }

    // ==================== 内部工具 ====================

    private Map<String, Object> toMap(FudaiOrder o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("phoneNo", o.getPhoneNo());
        m.put("orderNo", o.getOrderNo());
        m.put("expressNo", o.getExpressNo());
        m.put("product", o.getProduct());
        m.put("pickupCode", o.getPickupCode());
        m.put("orderAddress", o.getOrderAddress());
        m.put("orderTime", o.getOrderTime());
        m.put("isRebate", o.getIsRebate());
        m.put("followTime", o.getFollowTime());
        m.put("scanExpressNo", o.getScanExpressNo());
        m.put("pickedUp", o.getPickedUp());
        m.put("pickupTime", o.getPickupTime());
        return m;
    }

    private Object guard(String room, java.util.function.Supplier<Object> fn) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        try {
            return fn.get();
        } catch (Exception e) {
            log.warn("[房间 {}] 猛中福袋操作失败: {}", room, e.getMessage());
            return Resp.err(e.getMessage());
        }
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object v = body.get(key);
        return v == null ? null : v.toString();
    }

    /** id 解析：兼容数字与字符串；无值或非法返回 null */
    private static Long toLong(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            String s = v.toString().trim();
            return s.isEmpty() ? null : Long.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 是否为返利：兼容 0/1、"0"/"1"、true/false */
    private static Integer toInt(Object v) {
        if (v == null) {
            return 0;
        }
        if (v instanceof Boolean b) {
            return b ? 1 : 0;
        }
        if (v instanceof Number n) {
            return n.intValue() == 0 ? 0 : 1;
        }
        String s = v.toString().trim();
        return ("1".equals(s) || "true".equalsIgnoreCase(s) || "是".equals(s)) ? 1 : 0;
    }

    /** 布尔解析：兼容 true/false、"true"/"1"/"是"；无值视为 false */
    private static boolean toBool(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.intValue() != 0;
        }
        String s = v.toString().trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "是".equals(s);
    }
}
