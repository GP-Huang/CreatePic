package com.lcms.config;

import com.lcms.service.WarehouseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 异常快递对账：**固定 12 小时一轮**（刻意不放进「时间配置」，避免被改乱）。
 *
 * <p>解决的问题：真人已经在库管页把某个「异常快递」的单号扫码入库了，
 * 但每小时那轮「漏单自动入库」只处理**还没入库**的订单，所以永远匹配不上、
 * 异常快递页一直显示「未匹配」。
 *
 * <p>这个任务专门回头对账：拿 {@code updated_at} 为空的异常快递去
 * {@code lcms_order.scan_express_no}（已入库）里比，命中就标记为已匹配；
 * 订单没有入库图时，把异常快递的留证图共用过去（有图则不动）。
 *
 * <p>启动后 20 分钟跑第一次（错开启动期的其它任务），之后每 12 小时一次。
 */
@Slf4j
@Component
public class MissExpressReconcileScheduler {

    /** 固定间隔：12 小时 */
    private static final long INTERVAL_MS = 12 * 60 * 60 * 1000L;
    /** 启动后先等 20 分钟 */
    private static final long INITIAL_DELAY_MS = 20 * 60 * 1000L;

    private final WarehouseService warehouseService;

    public MissExpressReconcileScheduler(WarehouseService warehouseService) {
        this.warehouseService = warehouseService;
    }

    @Scheduled(fixedDelay = INTERVAL_MS, initialDelay = INITIAL_DELAY_MS)
    public void reconcile() {
        try {
            int n = warehouseService.reconcileMissExpress();
            if (n > 0) {
                log.info("异常快递对账完成：本次标记已匹配 {} 条", n);
            }
        } catch (Exception e) {
            log.error("异常快递对账失败：{}", e.getMessage(), e);
        }
    }
}
