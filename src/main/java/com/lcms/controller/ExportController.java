package com.lcms.controller;

import com.lcms.service.ExportMetaService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 导出字段元数据：供前端「选择导出字段」弹窗使用。
 *
 * GET /api/lcms/export/columns?table=lcms_account
 *   → { ok:true, data:{ table, columns:[{column,label,type,pk}] } }
 *
 * 只允许 ExportMetaService.ALLOWED_TABLES 里的表。
 */
@RestController
public class ExportController {

    private final ExportMetaService metaService;

    public ExportController(ExportMetaService metaService) {
        this.metaService = metaService;
    }

    @GetMapping("/api/lcms/export/columns")
    public Map<String, Object> columns(@RequestParam("table") String table) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("table", table);
        data.put("columns", metaService.columns(table));
        return Resp.ok(data);
    }
}
