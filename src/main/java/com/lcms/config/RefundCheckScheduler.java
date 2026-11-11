package com.lcms.config;

import com.lcms.service.RefundCheckService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 退款反查定时任务（只查「已跟单 + 没有快递单号」的订单）：
 *  - 下单 24 小时内：启动 1 分钟后一次，之后每 1 小时一次；
 *  - 下单 24 小时以后：启动 1 分钟后一次，之后每 4 小时一次，**不设上限**（一直查到入库为止）。
 * 间隔可用配置覆盖（默认值见注解）：
 *  - {@code lcms.refund-check.initial-delay-ms}（默认 60000 = 1 分钟）
 *  - {@code lcms.refund-check.recent-delay-ms}（默认 3600000 = 1 小时，0~24h 档）
 *  - {@code lcms.refund-check.aging-delay-ms}（默认 14400000 = 4 小时，>24h 档）
 * 反查命中（平台已不是跟单状态）→ 见 {@link RefundCheckService}。
 */
@Component
public class RefundCheckScheduler {

    private static final Logger log = LogManager.getLogger(RefundCheckScheduler.class);

    private final RefundCheckService refundCheckService;

    public RefundCheckScheduler(RefundCheckService refundCheckService) {
        this.refundCheckService = refundCheckService;
    }

    /** 下单 24 小时内：每小时 */
    @Scheduled(fixedDelayString = "${lcms.refund-check.recent-delay-ms:3600000}",
            initialDelayString = "${lcms.refund-check.initial-delay-ms:60000}")
    public void checkRecent() {
        run("下单24h内", 0, RefundCheckService.RECENT_TO_HOURS);
    }

    /** 24 小时以后：只要仍是「已跟单 + 未入库」，就每 4 小时查一次，不设上限 */
    @Scheduled(fixedDelayString = "${lcms.refund-check.aging-delay-ms:14400000}",
            initialDelayString = "${lcms.refund-check.initial-delay-ms:60000}")
    public void checkAging() {
        run("下单24h后", RefundCheckService.RECENT_TO_HOURS, RefundCheckService.AGING_TO_HOURS);
    }

    private void run(String label, int fromHours, int toHours) {
        try {
            int marked = refundCheckService.check(fromHours, toHours);
            if (marked > 0) {
                log.info("退款反查完成（{}，窗口 {}）：新标记被退款 {} 单",
                        label, RefundCheckService.windowLabel(fromHours, toHours), marked);
            }
        } catch (Exception e) {
            log.error("退款反查任务异常（{}）：{}", label, e.getMessage(), e);
        }
    }
}
