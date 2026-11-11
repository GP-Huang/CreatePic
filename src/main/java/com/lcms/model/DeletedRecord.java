package com.lcms.model;

import lombok.Data;

/**
 * 删除记录表实体：账号/订单删除时留存的完整快照。
 * tableName：来源表（account/order）；recordId：原表记录 id；
 * data：完整记录 JSON；deletedAt：删除时间。
 */
@Data
public class DeletedRecord {
    private Long id;           // 唯一 ID
    private String tableName;  // 来源表名（account/order）
    private Long recordId;     // 原表记录 ID
    private String data;       // 完整记录 JSON
    private String deletedAt;  // 删除时间
}
