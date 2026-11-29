package com.lcms.controller;

import com.lcms.service.FollowerService;
import com.zzz.RoomStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.ModelAndView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 跟单员页面（房间版）：需退款 / 需改地址 / 需要跟踪。
 * 入口显隐与接口权限见 FollowerService。
 */
@RestController
public class FollowerController {

    private final RoomStore roomStore;
    private final FollowerService service;

    public FollowerController(RoomStore roomStore, FollowerService service) {
        this.roomStore = roomStore;
        this.service = service;
    }

    @GetMapping("/{room}/zzz/follower.html")
    public Object page(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/zzz/follower.html");
    }

    /** 导航显隐：房间开关 && 该房间人员是跟单员 */
    @GetMapping("/{room}/api/zzz/follower-enabled")
    public Object enabled(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", service.enabled(room));
        return m;
    }

    /** 顶部统计（三个 Tab 的总数）+ 下单员下拉 */
    @GetMapping("/{room}/api/zzz/follower/summary")
    public Object summary(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        return service.summary(room);
    }

    /** 某个下单员的待办订单（按账号分组） */
    @GetMapping("/{room}/api/zzz/follower/orders")
    public Object orders(@PathVariable String room,
                         @RequestParam("personId") Long personId,
                         @RequestParam("tab") String tab) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        return service.orders(room, personId, tab);
    }

    /** Tab①：填写是否已退款 */
    @PostMapping("/{room}/api/zzz/follower/refund")
    public Object refund(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.saveRefund(room, toLong(body.get("orderId")), toInt(body.get("isRefunded")), str(body.get("remark")));
        return ok();
    }

    /** Tab②/③：人工申请退款（status → 被退款，订单进入 Tab①；写 refund_requested_at 审计时间） */
    @PostMapping("/{room}/api/zzz/follower/refund-request")
    public Object refundRequest(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.requestRefund(room, toLong(body.get("orderId")), str(body.get("from")), str(body.get("remark")));
        return ok();
    }

    /** Tab①：无需退款 → 流转到「需改地址」（status 改为直下商品，is_refunded=0） */
    @PostMapping("/{room}/api/zzz/follower/refund-to-direct")
    public Object refundToDirect(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.refundToDirect(room, toLong(body.get("orderId")), str(body.get("remark")));
        return ok();
    }

    /** Tab①：撤销人工退款申请，恢复原状态（按 follow_system 反推 已跟单/直下商品） */
    @PostMapping("/{room}/api/zzz/follower/refund-cancel")
    public Object refundCancel(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.cancelRefund(room, toLong(body.get("orderId")));
        return ok();
    }

    /** Tab② 第 1 步：填写快递单号 + 快递地址 */
    @PostMapping("/{room}/api/zzz/follower/express")
    public Object express(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        return ok(service.saveExpress(room, toLong(body.get("orderId")), str(body.get("expressNo")), str(body.get("expressAddress"))));
    }

    /** Tab② 第 1 步（替代）：没有快递单号 → 填写原因，当日流程结束 */
    @PostMapping("/{room}/api/zzz/follower/no-express")
    public Object noExpress(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.saveNoExpressReason(room, toLong(body.get("orderId")), str(body.get("reason")));
        return ok();
    }

    /** Tab② 第 2 步：已有快递单号 → 填写是否改地址（否则填原因） */
    @PostMapping("/{room}/api/zzz/follower/address-changed")
    public Object addressChanged(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.saveAddressChanged(room, toLong(body.get("orderId")),
                str(body.get("addressChanged")), str(body.get("addressChangeResult")),
                str(body.get("noChangeAddressReason")));
        return ok();
    }

    /** Tab③：修改快递单号（商家换单）→ 重置跟踪计时，旧单号记入历史 */
    @PostMapping("/{room}/api/zzz/follower/express-change")
    public Object expressChange(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        return ok(service.changeExpressNo(room, toLong(body.get("orderId")), str(body.get("expressNo")), str(body.get("reason"))));
    }

    /** Tab③：历史快递单号（改单号记录，新的在前） */
    @GetMapping("/{room}/api/zzz/follower/express-history")
    public Object expressHistory(@PathVariable String room, @RequestParam("orderId") Long orderId) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        return service.expressHistory(room, orderId);
    }

    /** Tab③：填写是否到货 + 取件码 + 备注 */
    @PostMapping("/{room}/api/zzz/follower/arrived")
    public Object arrived(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        service.saveArrived(room, toLong(body.get("orderId")), str(body.get("arrivedType")),
                str(body.get("pickupCode")), str(body.get("arrivedRemark")), str(body.get("arrivedImage")));
        return ok();
    }

    private static Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    /** 带数据的成功响应（前端用于同号重复提醒等提示，不影响业务） */
    private static Map<String, Object> ok(Object data) {
        Map<String, Object> m = ok();
        m.put("data", data);
        return m;
    }

    /**
     * 需改地址 Tab：「小区地址」按钮。
     *
     * <p>传 accountId 时优先返回**该账号地址里 code=community 的那一段**（新账号按 addr_codes 定位，
     * 老账号取第 3 段）；账号没有这一段（或未传 accountId）则与以前一样现随机一条。
     */
    @GetMapping("/{room}/api/zzz/follower/community-address")
    public Object communityAddress(@PathVariable String room,
                                   @RequestParam(value = "accountId", required = false) Long accountId) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("跟单员页面未开启");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("address", service.communityAddress(accountId));
        return m;
    }

    private static Long toLong(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Long.parseLong(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer toInt(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }
}
