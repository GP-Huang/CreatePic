package com.lcms.config;

import com.lcms.service.RebillService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 改单超时守护：每 10 分钟扫描一次，超过 60 分钟未提交新报单就自动还原。
 *
 * <p>扫描间隔 10 分钟 → 实际还原时刻落在「超时后 60~70 分钟」之间（原为每分钟扫一次，即 60~61 分钟）。
 * 拉长间隔的目的是减少与 {@code ShopRefreshService}（每 2 小时独占调度线程 1 分钟）的排队碰撞。
 */
@Component
public class RebillScheduler {

    private final RebillService rebillService;

    public RebillScheduler(RebillService rebillService) {
        this.rebillService = rebillService;
    }

    @Scheduled(fixedDelay = 600_000L, initialDelay = 30_000L)
    public void restoreTimeout() {
        rebillService.restoreExpired();
    }
}
