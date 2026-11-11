package com.rebate.dxt;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * DXT 选品库返利快照定时任务：每天 04:00 抓一次全量。
 * 逻辑见 {@link DxtSnapshotService#crawl()}；也可通过接口手动触发（同一天覆盖）。
 */
@Component
public class DxtSnapshotScheduler {

    private static final Logger log = LogManager.getLogger(DxtSnapshotScheduler.class);

    private final DxtSnapshotService service;

    public DxtSnapshotScheduler(DxtSnapshotService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 0 4 * * *")
    public void dailySnapshot() {
        try {
            service.crawl();
        } catch (Exception e) {
            log.error("DXT 返利快照任务异常：{}", e.getMessage(), e);
        }
    }
}
