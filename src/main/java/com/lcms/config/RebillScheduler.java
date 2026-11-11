package com.lcms.config;

import com.lcms.service.RebillService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 改单超时守护：每分钟扫描一次，超过 60 分钟未提交新报单就自动还原。
 */
@Component
public class RebillScheduler {

    private final RebillService rebillService;

    public RebillScheduler(RebillService rebillService) {
        this.rebillService = rebillService;
    }

    @Scheduled(fixedDelay = 60_000L, initialDelay = 30_000L)
    public void restoreTimeout() {
        rebillService.restoreExpired();
    }
}
