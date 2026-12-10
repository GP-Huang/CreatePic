package com.lcms.controller;

import com.lcms.config.FollowerDelayConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 跟单「时间配置」页：编辑表 {@code lcms_follower_delay} 里的小时数。
 *
 * <ul>
 *   <li>GET  /api/lcms/follower-delay          列表（含 启用位置 / 启用说明 / 时间间隔 / 插入时间 / 更新时间）</li>
 *   <li>POST /api/lcms/follower-delay/save     body {id, hours}，hours 只能是 0 或正整数</li>
 * </ul>
 *
 * <p><b>改完需要重启服务</b>才生效（{@link FollowerDelayConfig} 只在启动时读一次）。
 */
@RestController
public class FollowerDelayController {

    private static final Logger log = LogManager.getLogger(FollowerDelayController.class);

    /** 与 FollowerDelayConfig 保持一致的上限：一年 */
    private static final int MAX_HOURS = 8760;

    private final JdbcTemplate jdbc;

    public FollowerDelayController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/lcms/follower-delay")
    public Map<String, Object> list() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, config_key, config_name, hours, created_at, updated_at " +
                        "FROM lcms_follower_delay ORDER BY id");
        return Resp.ok(rows);
    }

    @PostMapping("/api/lcms/follower-delay/save")
    public Map<String, Object> save(@RequestBody Map<String, Object> body) {
        if (body == null || body.get("id") == null) {
            return Resp.err("缺少 id");
        }
        Long id;
        try {
            id = Long.parseLong(String.valueOf(body.get("id")).trim());
        } catch (NumberFormatException e) {
            return Resp.err("id 非法");
        }
        Object rawHours = body.get("hours");
        if (rawHours == null || String.valueOf(rawHours).trim().isEmpty()) {
            return Resp.err("时间间隔不能为空");
        }
        String hs = String.valueOf(rawHours).trim();
        int hours;
        try {
            // 只接受纯数字（不允许小数 / 负号 / 其它字符）
            if (!hs.matches("\\d+")) {
                return Resp.err("时间间隔只能是 0 或正整数（单位：小时）");
            }
            hours = Integer.parseInt(hs);
        } catch (NumberFormatException e) {
            return Resp.err("时间间隔超出范围（0~" + MAX_HOURS + " 小时）");
        }
        if (hours < 0 || hours > MAX_HOURS) {
            return Resp.err("时间间隔超出范围（0~" + MAX_HOURS + " 小时）");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT config_key, config_name FROM lcms_follower_delay WHERE id = ?", id);
        if (rows.isEmpty()) {
            return Resp.err("配置不存在（id=" + id + "）");
        }
        String key = String.valueOf(rows.get(0).get("config_key"));
        int n = jdbc.update("UPDATE lcms_follower_delay SET hours = ?, updated_at = datetime('now','localtime') WHERE id = ?",
                hours, id);
        if (n <= 0) {
            return Resp.err("保存失败");
        }
        log.info("跟单时间配置已修改：id={} key={} hours={}（重启后生效）", id, key, hours);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("configKey", key);
        m.put("hours", hours);
        return Resp.ok(m);
    }
}
