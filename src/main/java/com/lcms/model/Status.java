package com.lcms.model;

import lombok.Data;

/**
 * 跟单状态实体：已跟单 / 直下商品 / 被退款。
 */
@Data
public class Status {
    private Long id;      // 唯一 ID
    private String name;  // 状态名（已跟单/直下商品/被退款）
}
