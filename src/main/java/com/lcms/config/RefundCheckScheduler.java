package com.lcms.config;

import com.lcms.service.RefundCheckService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 退款反查定时任务（只查「已跟单 + 未入库」的订单）：
 *  - 下单 **10 天内**（0~240h）：启动 1 分钟后一次，之后每 1 小时一次；
 *  - 下单 **10 天后**（>240h）：启动 1 分钟后一次，之后每 4 小时一次，**不设上限**（一直查到入库为止）。
 * 间隔可用配置覆盖（默认值见注解）：
 *  - {@code lcms.refund-check.initial-delay-ms}（默认 60000 = 1 分钟）
 *  - {@code lcms.refund-check.recent-delay-ms}（默认 3600000 = 1 小时，10 天内档）
 *  - {@code lcms.refund-check.aging-delay-ms}（默认 14400000 = 4 小时，10 天后档）
 * 反查命中（平台已不是跟单状态）→ 见 {@link RefundCheckService}。
 */
@Component
public class RefundCheckScheduler {

    private static final Logger log = LogManager.getLogger(RefundCheckScheduler.class);

    private final RefundCheckService refundCheckService;

    public RefundCheckScheduler(RefundCheckService refundCheckService) {
        this.refundCheckService = refundCheckService;
    }

    /** 下单 10 天内（0~240h）：每小时 */
    @Scheduled(fixedDelayString = "${lcms.refund-check.recent-delay-ms:3600000}",
            initialDelayString = "${lcms.refund-check.initial-delay-ms:60000}")
    public void checkRecent() {
        run("下单10天内", 0, RefundCheckService.RECENT_TO_HOURS);
    }

    /** 下单 10 天后（>240h）：只要仍是「已跟单 + 未入库」，就每 4 小时查一次，不设上限 */
    @Scheduled(fixedDelayString = "${lcms.refund-check.aging-delay-ms:14400000}",
            initialDelayString = "${lcms.refund-check.initial-delay-ms:60000}")
    public void checkAging() {
        run("下单10天后", RefundCheckService.RECENT_TO_HOURS, RefundCheckService.AGING_TO_HOURS);
    }

    private void run(String label, int fromHours, int toHours) {
        long t0 = System.currentTimeMillis();
        try {
            int marked = refundCheckService.check(fromHours, toHours);
            // 每次运行都记一行（即使没命中），便于确认任务确实在跑；频率仅 2 条/小时
            log.info("退款反查完成（{}，窗口 {}）：新标记被退款 {} 单，耗时 {}ms",
                    label, RefundCheckService.windowLabel(fromHours, toHours), marked,
                    System.currentTimeMillis() - t0);
        } catch (Exception e) {
            log.error("退款反查任务异常（{}）：{}", label, e.getMessage(), e);
        }
    }
}
