package com.lcms.config;

import com.lcms.service.WarehouseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 漏录快递兜底：每 1 小时把 lcms_miss_express 里还没匹配的快递单号去 lcms_order 匹配，
 * 一旦跟单员后来补填了该快递单号，就按「人工扫码入库」同样的逻辑真正入库
 * （写 scan_express_no + picked_up=是 + 记「取件入库」流水），再把漏单标记为已匹配。
 *
 * <p>即：漏单匹配 = 由系统替库管补扫一次，而不是只更新漏单表的时间。
 */
@Slf4j
@Component
public class MissExpressScheduler {

    private final WarehouseService warehouseService;

    public MissExpressScheduler(WarehouseService warehouseService) {
        this.warehouseService = warehouseService;
    }

    @Scheduled(fixedDelay = 60 * 60 * 1000L, initialDelay = 60 * 1000L)
    public void matchMissExpress() {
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
