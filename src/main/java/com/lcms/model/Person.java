package com.lcms.model;

import lombok.Data;

import java.util.Map;

/**
 * 人员表实体：姓名、简称（地址名）、岗位名称（下单员/跟单员/库房/财务）、
 * 关联上下级（竖线 | 分割的 id 串）。
 */
@Data
public class Person {
    private Long id;           // 唯一 ID
    private String name;       // 姓名
    private String shortName;  // 简称（地址名）
    private String position;   // 岗位名称（下单员/跟单员/库房/财务）
    private String relations;  // 关联上下级（竖线 | 分割的 id 串）
    private String code;       // 短代号（A/B/.../AA，Excel 列名，创建时自动分配）

    /**
     * 该人员房间的功能开关（读自 data/room/{简称}/settings.json）。
     * <p>仅用于接口传输，<b>不落 lcms_person</b>（PersonRepository 的 SQL 不涉及本字段）。
     */
    private Map<String, Object> roomSettings;
}
