package com.lcms.config;

import com.lcms.service.WarehouseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 漏录快递兜底：把 lcms_miss_express 里还没匹配的快递单号去 lcms_order 匹配，
 * 一旦跟单员后来补填了该快递单号，就按「人工扫码入库」同样的逻辑真正入库
 * （写 scan_express_no + picked_up=是 + 记「取件入库」流水），再把漏单标记为已匹配。
 *
 * <p>即：漏单匹配 = 由系统替库管补扫一次，而不是只更新漏单表的时间。
 *
 * <p><b>调度方式</b>：为了能改成配置项（{@code lcms_follower_delay.miss_match}，小时），
 * 注解只能是固定心跳 —— <b>启动 5 分钟后</b>开始，之后<b>每分钟</b> tick 一次；
 * 每次 tick 只判断「距上次真正匹配是否已满配置的小时数」，没到就直接返回，
 * 到了才调 {@link WarehouseService#matchMissExpress()}。改配置重启即可生效。
 */
@Slf4j
@Component
public class MissExpressScheduler {

    /** 心跳间隔：每分钟醒一次（只看时间，不做任何查询） */
    private static final long TICK_MS = 60 * 1000L;
    /** 启动后先等 5 分钟，避开启动期的一堆初始化任务 */
    private static final long INITIAL_DELAY_MS = 5 * 60 * 1000L;

    private final WarehouseService warehouseService;
    private final FollowerDelayConfig delayConfig;

    /** 上次真正执行匹配的时间；0 = 还没跑过（第一次 tick 就跑） */
    private volatile long lastRunAt = 0L;

    public MissExpressScheduler(WarehouseService warehouseService, FollowerDelayConfig delayConfig) {
        this.warehouseService = warehouseService;
        this.delayConfig = delayConfig;
    }

    @Scheduled(fixedDelay = TICK_MS, initialDelay = INITIAL_DELAY_MS)
    public void tick() {
        long now = System.currentTimeMillis();
        long interval = delayConfig.getMissMatchHours() * 60L * 60 * 1000L;   // 下限 1 小时由配置类保证
        if (lastRunAt != 0L && now - lastRunAt < interval) {
            return;   // 还没到配置的间隔，本次什么都不做
        }
        lastRunAt = now;
        try {
            int n = warehouseService.matchMissExpress();
            if (n > 0) {
                log.info("漏录快递自动入库：{} 条", n);
            }
        } catch (Exception e) {
            log.error("漏录快递匹配失败：{}", e.getMessage(), e);
        }
    }
}
