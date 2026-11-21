package com.lcms.service;

import com.database.shangcheng.OrderRecord;
import com.database.shangcheng.OrderRecordRepository;
import com.lcms.config.FollowerDelayConfig;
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
 * 商城下单回查：报单时三平台都没跟上的订单（状态「商城下单」）在下单后 N 小时内反复查单，
 *  - 查到（任一平台跟单成功）→ 补报单记录 + 状态改「已跟单」，并回填跟单系统/产品/金额；
 *  - 满 N 小时仍查不到 → 状态改「商城跟单失败」。
 *
 * <p>N = 配置表 {@code lcms_follower_delay} 的 {@code mall_expire}（默认 24 小时，**下限 1 小时**，
 * 在「时间配置」页改，需重启生效），由 {@link FollowerDelayConfig#getMallExpireHours()} 提供。
 */
@Service
public class MallOrderFollowService {

    private static final Logger log = LogManager.getLogger(MallOrderFollowService.class);

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String STATUS_MALL = "商城下单";
    private static final String STATUS_FOLLOWED = "已跟单";
    private static final String STATUS_FAILED = "商城跟单失败";

    private final OrderRepository orderRepository;
    private final OrderRecordRepository orderRecordRepository;
    private final StatusRepository statusRepository;
    private final ReportService reportService;
    private final FollowerDelayConfig delayConfig;

    public MallOrderFollowService(OrderRepository orderRepository,
                                  OrderRecordRepository orderRecordRepository,
                                  StatusRepository statusRepository,
                                  ReportService reportService,
                                  FollowerDelayConfig delayConfig) {
        this.orderRepository = orderRepository;
        this.orderRecordRepository = orderRecordRepository;
        this.statusRepository = statusRepository;
        this.reportService = reportService;
        this.delayConfig = delayConfig;
    }

    /**
     * 执行一次回查：先补查 N 小时内的单，再把超时未跟上的改成「商城跟单失败」。
     * N = {@link FollowerDelayConfig#getMallExpireHours()}（默认 24，下限 1）。
     * 返回本次「查到并转已跟单」的单数。
     */
    public int check() {
        Long mallId = statusRepository.findIdByName(STATUS_MALL);
        Long followedId = statusRepository.findIdByName(STATUS_FOLLOWED);
        if (mallId == null || followedId == null) {
            log.warn("商城下单回查跳过：lcms_status 缺少「{}」或「{}」", STATUS_MALL, STATUS_FOLLOWED);
            return 0;
        }
        int hours = delayConfig.getMallExpireHours();

        // ① N 小时内的单，逐条去三平台查
        int followed = 0;
        List<Map<String, Object>> rows = orderRepository.findPendingByStatus(STATUS_MALL, hours);
        String now = LocalDateTime.now().format(FMT);
        for (Map<String, Object> row : rows) {
            Object idObj = row.get("orderId");
            Object accObj = row.get("accountId");
            String orderNo = str(row.get("orderNo"));
            if (idObj == null || orderNo == null || orderNo.isBlank()) {
                continue;
            }
            Long orderId = ((Number) idObj).longValue();
            Long accountId = accObj instanceof Number ? ((Number) accObj).longValue() : null;
            try {
                OrderRecord r = reportService.report(orderNo);
                if (r == null) {
                    continue; // 仍未跟上，等下一轮
                }
                r.setAccountId(accountId);
                r.setCreatedAt(now);
                r.setUpdatedAt(now);
                orderRecordRepository.upsert(r);
                orderRepository.markFollowed(orderId, followedId.intValue(), r.getMarket(), r.getProductName(),
                        num(r.getPayAmount()), num(r.getCommission()), num(r.getCommissionRate()));
                followed++;
                log.info("商城下单回查命中：orderNo={} orderId={} market={} → 已跟单",
                        orderNo, orderId, r.getMarket());
            } catch (Exception e) {
                log.error("商城下单回查失败：orderNo={} orderId={} {}", orderNo, orderId, e.getMessage(), e);
            }
        }

        // ② 超过 N 小时仍是「商城下单」→ 商城跟单失败
        Long failedId = statusRepository.findIdByName(STATUS_FAILED);
        if (failedId == null) {
            log.warn("lcms_status 缺少「{}」，跳过超时判定", STATUS_FAILED);
        } else {
            int expired = orderRepository.expirePendingByStatus(STATUS_MALL, failedId.intValue(), hours);
            if (expired > 0) {
                log.info("商城下单超时未跟上（{} 小时）：{} 单 → 「{}」", hours, expired, STATUS_FAILED);
            }
        }

        if (followed > 0) {
            log.info("商城下单回查完成：共检查 {} 单，转已跟单 {} 单", rows.size(), followed);
        }
        return followed;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String num(Double d) {
        return d == null ? null : String.valueOf(d);
    }
}
