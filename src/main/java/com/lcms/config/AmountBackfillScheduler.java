package com.lcms.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 金额空值兜底：定时把 order_record.commission 与 lcms_order 三个金额字段的空值补齐。
 * 逻辑与启动时一致（{@link LcmsSchema#backfillAmounts()}，幂等、只补空值、不覆盖已有值）。
 */
@Slf4j
@Component
public class AmountBackfillScheduler {

    private final LcmsSchema lcmsSchema;

    public AmountBackfillScheduler(LcmsSchema lcmsSchema) {
        this.lcmsSchema = lcmsSchema;
    }

    @Scheduled(fixedDelay = 5 * 60 * 1000L, initialDelay = 60 * 1000L)
    public void fillEmptyAmounts() {
        try {
            lcmsSchema.backfillAmounts();
        } catch (Exception e) {
            log.error("金额空值补齐失败：{}", e.getMessage(), e);
        }
    }
}
