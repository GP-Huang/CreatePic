package com.lcms.controller;

import com.lcms.repository.ColumnConfigRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 列表「显示字段」配置：账号 / 订单 / WC 三个页面共用。
 *
 * <ul>
 *   <li>GET  /api/lcms/column-config?page=account|order|wc</li>
 *   <li>POST /api/lcms/column-config/save  body {page, items:[{column, show, label}]}</li>
 * </ul>
 */
@RestController
public class ColumnConfigController {

    private static final Logger log = LogManager.getLogger(ColumnConfigController.class);

    private final ColumnConfigRepository repo;

    public ColumnConfigController(ColumnConfigRepository repo) {
        this.repo = repo;
    }

    @GetMapping("/api/lcms/column-config")
    public Map<String, Object> list(@RequestParam("page") String page) {
        if (!ColumnConfigRepository.isSupportedPage(page)) {
            return Resp.err("不支持的页面：" + page);
        }
        List<Map<String, Object>> cols = repo.list(page);
        log.debug("显示字段配置：page={} 共{}列", page, cols.size());
        return Resp.ok(cols);
    }

    @PostMapping("/api/lcms/column-config/save")
    @SuppressWarnings("unchecked")
    public Map<String, Object> save(@RequestBody Map<String, Object> body) {
        String page = body == null ? null : String.valueOf(body.get("page"));
        if (!ColumnConfigRepository.isSupportedPage(page)) {
            return Resp.err("不支持的页面：" + page);
        }
        Object raw = body.get("items");
        if (!(raw instanceof List<?> items) || items.isEmpty()) {
            return Resp.err("没有要保存的字段");
        }
        int n = 0;
        for (Object o : items) {
            if (!(o instanceof Map<?, ?> it)) {
                continue;
            }
            Map<String, Object> m = (Map<String, Object>) it;
            String column = m.get("column") == null ? null : String.valueOf(m.get("column"));
            Object showObj = m.get("show");
            int show = 1;
            if (showObj instanceof Boolean b) {
                show = b ? 1 : 0;
            } else if (showObj != null) {
                try {
                    show = Integer.parseInt(String.valueOf(showObj)) == 0 ? 0 : 1;
                } catch (NumberFormatException ignored) {
                    show = 1;
                }
            }
            String label = m.get("label") == null ? null : String.valueOf(m.get("label"));
            // sort 可选：不传则保持库里原有顺序（兼容旧前端）
            Integer sort = null;
            Object sortObj = m.get("sort");
            if (sortObj instanceof Number num) {
                sort = num.intValue();
            } else if (sortObj != null) {
                try {
                    sort = Integer.parseInt(String.valueOf(sortObj).trim());
                } catch (NumberFormatException ignored) {
                    sort = null;
                }
            }
            n += repo.saveItem(page, column, show, label, sort);
        }
        log.info("显示字段配置保存：page={} 更新{}行", page, n);
        return Resp.ok(n);
    }
}
