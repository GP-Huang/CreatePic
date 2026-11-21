package com.lcms.service;

import com.database.shangcheng.OrderRecordRepository;
import com.lcms.repository.OrderRepository;
import com.lcms.repository.StatusRepository;
import com.shangcheng.service.ReportService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 退款反查：把「已跟单 且 还没入库（{@code scan_express_no} 为空）」的订单拿去对应平台重新查一次，
 * 不看 {@code arrived} 是否到货；只要仍在已跟单且未入库，就按对应平台做反查。
 * 已经不是跟单状态（或平台查不到该单）→ 记为被退款：
 *  - {@code lcms_order.status} = 被退款的 lcms_status.id（当前库里是 3）
 *  - {@code order_record.refundDetected = 1}、{@code refundDetectedAt = 发现时间}
 * 平台字段（如 {@code statusText}）与人工字段 {@code isRefunded} 都不动。
 * 只读平台数据，不调用任何写接口（fsg 的查询接口本身即报单，故反查前不做提交）。
 */
@Service
public class RefundCheckService {

    private static final Logger log = LogManager.getLogger(RefundCheckService.class);

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 分档一：下单 0~240 小时（**10 天内**，未入库）→ 每小时查一次 */
    public static final int RECENT_TO_HOURS = 240;
    /** 分档二：下单 240 小时（**10 天**）以后 → 每 4 小时查一次，**不设上限**（一直查到入库为止） */
    public static final int AGING_TO_HOURS = Integer.MAX_VALUE;
    private static final String STATUS_FOLLOWED = "已跟单";
    private static final String STATUS_REFUNDED = "被退款";

    private final OrderRepository orderRepository;
    private final OrderRecordRepository orderRecordRepository;
    private final StatusRepository statusRepository;
    private final ReportService reportService;

    public RefundCheckService(OrderRepository orderRepository,
                              OrderRecordRepository orderRecordRepository,
                              StatusRepository statusRepository,
                              ReportService reportService) {
        this.orderRepository = orderRepository;
        this.orderRecordRepository = orderRecordRepository;
        this.statusRepository = statusRepository;
        this.reportService = reportService;
    }

    /**
     * 执行一次反查，返回本次新标记为「被退款」的订单数。
     * 单笔异常只记日志，不影响其它订单。
     *
     * @param fromHours 时间窗下限（小时，≤0 表示不限）
     * @param toHours   时间窗上限（小时，含）
     */
    public int check(int fromHours, int toHours) {
        Long refundStatusId = statusRepository.findIdByName(STATUS_REFUNDED);
        if (refundStatusId == null) {
            log.warn("退款反查跳过：lcms_status 里没有「{}」状态", STATUS_REFUNDED);
            return 0;
        }
        List<Map<String, Object>> rows = orderRepository.findForRefundCheck(STATUS_FOLLOWED, fromHours, toHours);
        if (rows.isEmpty()) {
            return 0;
        }
        String now = LocalDateTime.now().format(FMT);
        int marked = 0;
        for (Map<String, Object> row : rows) {
            Object idObj = row.get("orderId");
            String orderNo = str(row.get("orderNo"));
            String market = str(row.get("market"));
            if (idObj == null || orderNo == null || orderNo.isBlank()) {
                continue;
            }
            Long orderId = ((Number) idObj).longValue();
            try {
                Boolean following = reportService.stillFollowing(market, orderNo);
                if (following == null) {
                    // 查询失败（无 token / 接口异常）：不能据此判退款，下次再查
                    continue;
                }
                if (following) {
                    continue;
                }
                orderRepository.updateStatusId(orderId, refundStatusId.intValue());
                orderRecordRepository.markRefundedByOrderId(orderNo, now);
                marked++;
                log.info("退款反查命中：platform={} orderNo={} orderId={} 窗口{} → 标记「{}」(status={})",
                        market, orderNo, orderId, windowLabel(fromHours, toHours), STATUS_REFUNDED, refundStatusId);
            } catch (Exception e) {
                log.error("退款反查失败：platform={} orderNo={} orderId={} {}",
                        market, orderNo, orderId, e.getMessage(), e);
            }
        }
        if (marked > 0) {
            log.info("退款反查完成（窗口 {}）：共检查 {} 单，新标记被退款 {} 单",
                    windowLabel(fromHours, toHours), rows.size(), marked);
        }
        return marked;
    }

    /** 窗口文字：0~240h / 240~∞h（避免日志里出现 2147483647） */
    public static String windowLabel(int fromHours, int toHours) {
        String to = toHours == Integer.MAX_VALUE ? "∞" : String.valueOf(toHours);
        return Math.max(fromHours, 0) + "~" + to + "h";
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
