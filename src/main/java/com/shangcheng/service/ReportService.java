package com.shangcheng.service;

import com.database.shangcheng.OrderRecord;
import com.database.shangcheng.Shop;
import com.database.shangcheng.ShopRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.shangcheng.bps.service.BpsAuthService;
import com.shangcheng.bps.service.BpsClient;
import com.shangcheng.dxt.service.DxtAuthService;
import com.shangcheng.dxt.service.DxtClient;
import com.shangcheng.fsg.service.FsgAuthService;
import com.shangcheng.fsg.service.FsgClient;
import com.shangcheng.zds.service.ZdsAuthService;
import com.shangcheng.zds.service.ZdsClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 报单服务：把「报单（提交认领）+ 查单（拿明细）」统一封装，供取号功能调用。
 *
 * 三平台语义（见各接口文档）：
 *  - dxt：POST /orders/claim/search（查）、POST /orders/claim/report（报单提交）
 *  - fsg：POST /prod-api/orders/report/list（报单查询，无独立提交接口，查询即报单）
 *  - zds：GET  /user/reportRecord/index（查）、POST /user/reportRecord/commit（提交认领）
 *  - bps：POST mall/bdOrderReport/queryOrderSimpleByOrderSnList（查）、
 *         POST mall/bdOrderReport/addOrderReportWeb（报单提交，只传订单号）
 *
 * 判定「已跟单」：
 *  - dxt/fsg：status ∈ {1, 4}
 *  - zds：bind_status == 2（已绑定）
 *  - bps：reportStatus == 1（已跟单）
 *
 * 返回 null 表示各平台均未跟单（= 直下商品）。
 */
@Service
public class ReportService {

    private static final Logger log = LogManager.getLogger(ReportService.class);

    private final DxtClient dxtClient;
    private final FsgClient fsgClient;
    private final ZdsClient zdsClient;
    private final BpsClient bpsClient;
    private final DxtAuthService dxtAuth;
    private final FsgAuthService fsgAuth;
    private final ZdsAuthService zdsAuth;
    private final BpsAuthService bpsAuth;
    private final ShopRepository shopRepository;

    public ReportService(DxtClient dxtClient,
                         FsgClient fsgClient,
                         ZdsClient zdsClient,
                         BpsClient bpsClient,
                         DxtAuthService dxtAuth,
                         FsgAuthService fsgAuth,
                         ZdsAuthService zdsAuth,
                         BpsAuthService bpsAuth,
                         ShopRepository shopRepository) {
        this.dxtClient = dxtClient;
        this.fsgClient = fsgClient;
        this.zdsClient = zdsClient;
        this.bpsClient = bpsClient;
        this.dxtAuth = dxtAuth;
        this.fsgAuth = fsgAuth;
        this.zdsAuth = zdsAuth;
        this.bpsAuth = bpsAuth;
        this.shopRepository = shopRepository;
    }

    /**
     * 对单个订单号报单：先提交（认领），再依次查三平台；返回第一个已跟单的明细。
     * 三平台均未跟单返回 null（直下商品）。重复报单等同查单，提交失败不影响查单。
     *
     * <p><b>注：</b>若查不到而且有平台“未登录/查询异常”，说明结果不可信（该单可能就在那个平台），
     * 这里直接抛异常，避免被当成「直下商品」落库。要拿到完整信息用 {@link #reportChecked(String)}。</p>
     */
    public OrderRecord report(String orderNo) {
        ReportOutcome out = reportChecked(orderNo);
        if (out.getRecord() == null && !out.getUnavailable().isEmpty()) {
            throw new IllegalStateException("商城平台未登录/不可用：" + String.join("、", out.getUnavailable())
                    + "；无法确认订单是否已跟单，请先到商城页登录后重试");
        }
        return out.getRecord();
    }

    /**
     * 报单（不抛“平台不可用”异常），把每个平台的可用性一起返回，供需要自行处理的前端/定时任务使用。
     */
    public ReportOutcome reportChecked(String orderNo) {
        submitAll(orderNo);
        List<String> issues = new ArrayList<>();

        OrderRecord r = queryDxt(orderNo, issues);
        if (r != null) {
            return new ReportOutcome(r, issues);
        }
        r = queryFsg(orderNo, issues);
        if (r != null) {
            return new ReportOutcome(r, issues);
        }
        r = queryZds(orderNo, issues);
        if (r != null) {
            return new ReportOutcome(r, issues);
        }
        r = queryBps(orderNo, issues);
        return new ReportOutcome(r, issues);
    }

    /** 报单结果：命中记录（null=未跟单）+ 本次不可用的平台列表 */
    public static final class ReportOutcome {
        private final OrderRecord record;
        private final List<String> unavailable;

        ReportOutcome(OrderRecord record, List<String> unavailable) {
            this.record = record;
            this.unavailable = unavailable == null ? List.of() : List.copyOf(unavailable);
        }

        public OrderRecord getRecord() {
            return record;
        }

        /** 形如 ["DXT 未登录"]、["FSG 查询异常"]；空列表=三个平台都正常查过 */
        public List<String> getUnavailable() {
            return unavailable;
        }
    }

    // ==================== 报单（提交） ====================

    private void submitAll(String orderNo) {
        submitDxt(orderNo);
        submitZds(orderNo);
        submitBps(orderNo);
        // fsg 无独立提交接口：POST /prod-api/orders/report/list 查询即报单
    }

    private void submitDxt(String orderNo) {
        String token = dxtAuth.currentToken();
        if (blank(token)) {
            return;
        }
        try {
            dxtClient.claimReport(token, List.of(orderNo));
        } catch (Exception e) {
            log.warn("dxt 报单提交失败（忽略，继续查单）orderNo={}: {}", orderNo, e.getMessage());
        }
    }

    private void submitZds(String orderNo) {
        String token = zdsAuth.currentToken();
        if (blank(token)) {
            return;
        }
        try {
            zdsClient.reportRecordCommit(token, orderNo);
        } catch (Exception e) {
            log.warn("zds 报单提交失败（忽略，继续查单）orderNo={}: {}", orderNo, e.getMessage());
        }
    }

    /** bps 报单：body {qdAccountId, thirdOrderSnList}，重复/无效由上游分类，不抛错 */
    private void submitBps(String orderNo) {
        String token = bpsAuth.currentToken();
        String userId = bpsAuth.currentUserId();
        if (blank(token) || blank(userId)) {
            return;
        }
        try {
            bpsClient.addOrderReport(token, userId, userId, List.of(orderNo));
        } catch (Exception e) {
            log.warn("bps 报单提交失败（忽略，继续查单）orderNo={}: {}", orderNo, e.getMessage());
        }
    }

    // ==================== 查单 ====================

    private OrderRecord queryDxt(String orderNo, List<String> issues) {
        String token = dxtAuth.currentToken();
        if (blank(token)) {
            log.warn("dxt 未登录，跳过查单（结果不可信）orderNo={}", orderNo);
            issues.add("DXT");
            return null;
        }
        try {
            JsonNode data = dxtClient.claimSearch(token, List.of(orderNo));
            if (data == null || !data.isArray() || data.isEmpty()) {
                return null;
            }
            JsonNode r = data.get(0);
            int status = asInt(r, "status");
            if (status != 1 && status != 4) {
                return null;
            }
            OrderRecord o = new OrderRecord();
            o.setMarket("dxt");
            o.setOrderId(r.path("orderId").asText(orderNo));
            o.setShopName(r.path("shopName").asText(""));
            o.setProductName(r.path("productName").asText(""));
            o.setProductImg(r.path("productImg").asText(""));
            o.setShareLink(r.path("link").asText(""));
            o.setPayAmount(asDouble(r, "payAmount"));
            o.setCommissionRate(asDouble(r, "commissionRate"));
            o.setCommission(asDouble(r, "estimatedCommission"));
            o.setQuantity(asInt(r, "quantity"));
            o.setStatusCode(status);
            o.setStatusText(r.path("statusText").asText("已跟单"));
            o.setOrderCreateTime(r.path("createdAt").asText(""));
            o.setReportTime(r.path("reportedAt").asText(""));
            return o;
        } catch (Exception e) {
            if (isOrderFormatIssue(e.getMessage())) {
                // 单号格式不被接受 → 该单在这个平台必然查不到，不能算「平台不可用」
                log.info("dxt 查单：订单号不被接受（视为该平台无此单）orderNo={}: {}", orderNo, e.getMessage());
                return null;
            }
            log.warn("dxt 查单失败 orderNo={}: {}", orderNo, e.getMessage());
            issues.add("DXT");
            return null;
        }
    }

    private OrderRecord queryFsg(String orderNo, List<String> issues) {
        String token = fsgAuth.currentToken();
        if (blank(token)) {
            log.warn("fsg 未登录，跳过查单（结果不可信）orderNo={}", orderNo);
            issues.add("FSG");
            return null;
        }
        try {
            JsonNode root = fsgClient.reportList(token, List.of(orderNo));
            JsonNode data = root == null ? null : root.path("data");
            if (data == null || !data.isArray() || data.isEmpty()) {
                return null;
            }
            JsonNode r = data.get(0);
            int status = asInt(r, "status");
            if (status != 1 && status != 4) {
                return null;
            }
            OrderRecord o = new OrderRecord();
            o.setMarket("fsg");
            o.setOrderId(r.path("orderId").asText(orderNo));
            o.setShopName(r.path("shopName").asText(""));
            o.setProductName(r.path("productName").asText(""));
            String link = r.path("wechatMiniAppLink").asText("");
            o.setShareLink(link);
            o.setPayAmount(asDouble(r, "totalPayAmount"));
            o.setQuantity(asInt(r, "itemNum"));
            o.setStatusCode(status);
            o.setStatusText("已跟单");
            o.setAfterSalesStatus(r.path("afterSalesStatus").asText(""));
            o.setRiskType(asInt(r, "riskType"));
            o.setOrderCreateTime(r.path("orderCreateTime").asText(""));
            o.setReportTime(r.path("reportingTime").asText(""));
            // fsg 报单列表不返回佣金，按返利链接匹配本店配置的佣金率
            Shop shop = findShopByLink("fsg", link);
            if (shop != null && shop.getCommissionRate() != null) {
                o.setCommissionRate(shop.getCommissionRate());
            }
            return o;
        } catch (Exception e) {
            if (isOrderFormatIssue(e.getMessage())) {
                // 单号格式不被接受 → 该单在 FSG 必然查不到，不能算「平台未登录/不可用」
                log.info("fsg 查单：订单号不被接受（视为该平台无此单）orderNo={}: {}", orderNo, e.getMessage());
                return null;
            }
            log.warn("fsg 查单失败 orderNo={}: {}", orderNo, e.getMessage());
            issues.add("FSG");
            return null;
        }
    }

    private OrderRecord queryZds(String orderNo, List<String> issues) {
        String token = zdsAuth.currentToken();
        if (blank(token)) {
            log.warn("zds 未登录，跳过查单（结果不可信）orderNo={}", orderNo);
            issues.add("ZDS");
            return null;
        }
        try {
            JsonNode root = zdsClient.reportRecordIndex(token, orderNo);
            JsonNode items = root == null ? null : root.path("data").path("items");
            if (items == null || !items.isArray() || items.isEmpty()) {
                return null;
            }
            JsonNode rec = items.get(0);
            int bindStatus = asInt(rec, "bind_status");
            if (bindStatus != 2) {
                return null;
            }
            JsonNode order = rec.path("order");
            OrderRecord o = new OrderRecord();
            o.setMarket("zds");
            o.setOrderId(rec.path("trade_id").asText(orderNo));
            o.setShopName(order.path("shop_name").asText(""));
            o.setProductName(order.path("item_title").asText(""));
            o.setProductImg(order.path("item_img").asText(""));
            o.setShareLink(order.path("wechat_mini_app_link").asText(""));
            o.setPayAmount(parseMoney(order.path("pay_price")));
            o.setCommissionRate(parseMoney(rec.path("commission_rate")));
            o.setCommission(parseMoney(rec.path("commission")));
            o.setQuantity(asInt(order, "item_num"));
            o.setBindStatus(bindStatus);
            o.setStatusText(order.path("order_order_desc").asText("已绑定"));
            o.setSettleStatus(asInt(rec, "settle_status"));
            o.setSettleAmount(parseMoney(rec.path("settle_amount")));
            o.setSettleTime(rec.path("settle_time").asText(""));
            o.setRefundTime(order.path("refund_time").asText(""));
            o.setRefundAmount(parseMoney(order.path("refund_amount")));
            o.setRiskType(asInt(order, "risk_type"));
            o.setAfterSalesStatus(order.path("after_sales_status").asText(""));
            o.setOrderCreateTime(order.path("order_create_time").asText(""));
            o.setReportTime(rec.path("created_at").asText(""));
            o.setSelfRemark(rec.path("self_remark").asText(""));
            return o;
        } catch (Exception e) {
            if (isOrderFormatIssue(e.getMessage())) {
                // 单号格式不被接受 → 该单在 ZDS 必然查不到，不能算「平台不可用」
                log.info("zds 查单：订单号不被接受（视为该平台无此单）orderNo={}: {}", orderNo, e.getMessage());
                return null;
            }
            log.warn("zds 查单失败 orderNo={}: {}", orderNo, e.getMessage());
            issues.add("ZDS 查询异常");
            return null;
        }
    }

    /**
     * BPS 查单：按抖音订单号查，reportStatus=1 视为已跟单。
     * 上游不返回店铺名与佣金 → 按返利链接回填本地店铺配置（与 fsg 一致）。
     */
    private OrderRecord queryBps(String orderNo, List<String> issues) {
        String token = bpsAuth.currentToken();
        String userId = bpsAuth.currentUserId();
        if (blank(token) || blank(userId)) {
            log.warn("bps 未登录，跳过查单（结果不可信）orderNo={}", orderNo);
            issues.add("BPS");
            return null;
        }
        try {
            JsonNode data = bpsClient.queryOrdersBySn(token, userId, List.of(orderNo));
            JsonNode list = data == null ? null : data.path("orderList");
            if (list == null || !list.isArray() || list.isEmpty()) {
                return null;
            }
            JsonNode r = list.get(0);
            Integer reportStatus = asInt(r, "reportStatus");
            if (reportStatus == null || reportStatus != 1) {   // 1 = 已跟单
                return null;
            }
            String link = r.path("wechatMiniAppLink").asText("");
            OrderRecord o = new OrderRecord();
            o.setMarket("bps");
            o.setOrderId(r.path("thirdOrderSn").asText(orderNo));
            o.setProductName(r.path("goodsName").asText(""));
            o.setProductImg(r.path("goodsThumbnailUrl").asText(""));
            o.setShareLink(link);
            o.setPayAmount(asDouble(r, "orderAmount"));        // 单位：元
            o.setStatusCode(reportStatus);
            o.setStatusText("已跟单");
            o.setOrderCreateTime(msToTime(r.path("payTime").asLong(0)));
            o.setReportTime(msToTime(r.path("reportTime").asLong(0)));
            Shop shop = findShopByLink("bps", link);
            if (shop != null) {
                o.setShopName(shop.getShopName());
                if (shop.getCommissionRate() != null) {
                    o.setCommissionRate(shop.getCommissionRate());
                }
            }
            return o;
        } catch (Exception e) {
            if (isOrderFormatIssue(e.getMessage())) {
                log.info("bps 查单：订单号不被接受（视为该平台无此单）orderNo={}: {}", orderNo, e.getMessage());
                return null;
            }
            log.warn("bps 查单失败 orderNo={}: {}", orderNo, e.getMessage());
            issues.add("BPS");
            return null;
        }
    }

    /** 毫秒时间戳 → yyyy-MM-dd HH:mm:ss（bps 的时间是毫秒数字，其他平台是字符串） */
    private static String msToTime(long ms) {
        if (ms <= 0) {
            return "";
        }
        return java.time.Instant.ofEpochMilli(ms)
                .atZone(java.time.ZoneId.of("Asia/Shanghai"))
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    /**
     * 平台返回的「订单号格式不对」这类**业务错误**：说明该单在这个平台必然查不到，
     * 不能当作「平台未登录/不可用」（否则会误报成登录问题、并误拦保存）。
     */
    private static boolean isOrderFormatIssue(String msg) {
        if (msg == null) {
            return false;
        }
        String s = msg.trim();
        return s.contains("订单号格式") || s.contains("订单号不正确") || s.contains("订单号非法")
                || s.contains("订单号为空") || s.contains("订单号不能为空");
    }

    // ==================== 反查退款 ====================

    /**
     * 反查订单当前是否仍是「跟单成功」状态（退款反查用，只读，不改库）。
     *
     * @return {@code TRUE}=仍跟单；{@code FALSE}=已不是跟单状态（按需求记为被退款）；
     *         {@code NULL}=查询失败（无 token / 接口异常 / 返回结构异常），不能据此判定
     */
    public Boolean stillFollowing(String market, String orderNo) {
        if (blank(market) || blank(orderNo)) {
            return null;
        }
        switch (market.trim().toLowerCase()) {
            case "dxt":
                return dxtFollowing(orderNo);
            case "fsg":
                return fsgFollowing(orderNo);
            case "zds":
                return zdsFollowing(orderNo);
            default:
                log.warn("反查跟单状态：未知平台 market={} orderNo={}", market, orderNo);
                return null;
        }
    }

    private Boolean dxtFollowing(String orderNo) {
        String token = dxtAuth.currentToken();
        if (blank(token)) {
            return null;
        }
        try {
            JsonNode data = dxtClient.claimSearch(token, List.of(orderNo));
            if (data == null || !data.isArray()) {
                return null;
            }
            if (data.isEmpty()) {
                return false;
            }
            int status = asInt(data.get(0), "status");
            return status == 1 || status == 4;
        } catch (Exception e) {
            log.warn("dxt 反查跟单状态失败 orderNo={}: {}", orderNo, e.getMessage());
            return null;
        }
    }

    private Boolean fsgFollowing(String orderNo) {
        String token = fsgAuth.currentToken();
        if (blank(token)) {
            return null;
        }
        try {
            JsonNode root = fsgClient.reportList(token, List.of(orderNo));
            JsonNode data = root == null ? null : root.path("data");
            if (data == null || !data.isArray()) {
                return null;
            }
            if (data.isEmpty()) {
                return false;
            }
            JsonNode r = data.get(0);
            int status = asInt(r, "status");
            if (status != 1 && status != 4) {
                return false;
            }
            // FSG 退款【不会】改 status（仍是 1 / 4），只体现在 flowPoint=「退款」、
            // afterSalesStatus 变成非「1」、totalPayAmount 归零 —— 这些信号出现即视为已退款
            if (fsgRefunded(r)) {
                log.info("fsg 反查：判定已退款 orderNo={} flowPoint={} afterSalesStatus={} totalPayAmount={}",
                        orderNo, r.path("flowPoint").asText(""),
                        r.path("afterSalesStatus").asText(""),
                        r.path("totalPayAmount").asText(""));
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("fsg 反查跟单状态失败 orderNo={}: {}", orderNo, e.getMessage());
            return null;
        }
    }

    /**
     * FSG 退款判定（只读上游字段，不改库）。
     * <p>实测：订单退款后 {@code status} 仍为 1，但 {@code flowPoint} 变为「退款」、
     * {@code afterSalesStatus} 由「1」（正常）变为其它值、{@code totalPayAmount} 归零。</p>
     */
    private static boolean fsgRefunded(JsonNode r) {
        String flow = r.path("flowPoint").asText("").trim();
        if (flow.contains("退款") || flow.contains("退货")) {
            return true;
        }
        // afterSalesStatus：1 = 正常（库里 17 条 fsg 记录全是 1），其它值视为已退款/售后中
        String after = r.path("afterSalesStatus").asText("").trim();
        return !after.isEmpty() && !"1".equals(after);
    }

    private Boolean zdsFollowing(String orderNo) {
        String token = zdsAuth.currentToken();
        if (blank(token)) {
            return null;
        }
        try {
            JsonNode root = zdsClient.reportRecordIndex(token, orderNo);
            JsonNode items = root == null ? null : root.path("data").path("items");
            if (items == null || !items.isArray()) {
                return null;
            }
            if (items.isEmpty()) {
                return false;
            }
            return asInt(items.get(0), "bind_status") == 2;
        } catch (Exception e) {
            log.warn("zds 反查跟单状态失败 orderNo={}: {}", orderNo, e.getMessage());
            return null;
        }
    }

    // ==================== 工具 ====================

    private Shop findShopByLink(String market, String link) {
        if (blank(link)) {
            return null;
        }
        for (Shop s : shopRepository.findByMarket(market)) {
            if (link.equals(s.getShareLink())) {
                return s;
            }
        }
        return null;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static Double asDouble(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.path(field);
        if (v == null || v.isMissingNode() || v.isNull()) {
            return null;
        }
        if (v.isTextual() && v.asText().isBlank()) {
            return null;
        }
        try {
            return v.asDouble();
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer asInt(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.path(field);
        if (v == null || v.isMissingNode() || v.isNull()) {
            return null;
        }
        if (v.isTextual() && v.asText().isBlank()) {
            return null;
        }
        try {
            return v.asInt();
        } catch (Exception e) {
            return null;
        }
    }

    private static Double parseMoney(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asText("").trim();
        if (s.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return null;
        }
    }
}
