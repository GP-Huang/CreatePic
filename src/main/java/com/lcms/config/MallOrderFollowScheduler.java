package com.lcms.config;

import com.lcms.service.MallOrderFollowService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 商城下单回查定时任务：启动 1 分钟后一次，之后每 30 分钟一次。
 * 见 {@link MallOrderFollowService}（商城下单 24h 内反复查单 → 查到转已跟单，超时转商城跟单失败）。
 */
@Component
public class MallOrderFollowScheduler {

    private static final Logger log = LogManager.getLogger(MallOrderFollowScheduler.class);

    private final MallOrderFollowService mallOrderFollowService;

    public MallOrderFollowScheduler(MallOrderFollowService mallOrderFollowService) {
        this.mallOrderFollowService = mallOrderFollowService;
    }

    @Scheduled(fixedDelay = 30 * 60 * 1000L, initialDelay = 60 * 1000L)
    public void checkMallOrders() {
        try {
            mallOrderFollowService.check();
        } catch (Exception e) {
            log.error("商城下单回查任务异常：{}", e.getMessage(), e);
        }
    }
}
