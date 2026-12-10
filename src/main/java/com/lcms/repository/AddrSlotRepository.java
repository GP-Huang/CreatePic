package com.lcms.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地址按钮配置（{@code lcms_addr_slot}）：取号页每个地址按钮一行。
 *
 * <p>{@code rule} 存该按钮的生成规则 JSON（各类按钮结构不同）：
 * <ul>
 *   <li>{@code randN}（随机地址）：{@code {"rule":"hz|nation|lib"}}</li>
 *   <li>{@code fq}（飞区）：{@code {"name":"","phone":"","province":"浙江省","city":"杭州市"}}</li>
 *   <li>{@code fd}（飞区详细）：{@code {"prefix":"…","areaMax":0,"buildingMax":18,"floorMax":6,"roomMax":0,"code":""}}</li>
 *   <li>{@code nearby}（附近地址，地址库随机）：{@code {}}</li>
 *   <li>{@code community}（小区地址）：{@code {"name":"迪","phone":"…","region":"…","detail":"…","areaMax":0,"buildingMax":30,"floorMax":4,"roomMax":999,"code":""}}</li>
 * </ul>
 *
 * <p>注意：不能用 {@code xxx AS camelCase} 别名（Spring 的 ColumnMapRowMapper 会把列名转小写），这里显式拼 map。
 */
@Repository
public class AddrSlotRepository {

    private final JdbcTemplate jdbc;

    public AddrSlotRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Map<String, Object> toMap(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("code", rs.getString("code"));
        m.put("label", rs.getString("label"));
        m.put("sortNo", rs.getInt("sort_no"));
        m.put("enabled", rs.getInt("enabled"));
        m.put("kind", rs.getString("kind"));
        m.put("rule", rs.getString("rule"));
        m.put("remark", rs.getString("remark"));
        return m;
    }

    /** 全部配置，按 sort_no（从小到大）再按 id 排序 */
    public List<Map<String, Object>> listAll() {
        return jdbc.query("SELECT id, code, label, sort_no, enabled, kind, rule, remark " +
                "FROM lcms_addr_slot ORDER BY sort_no, id", (rs, i) -> toMap(rs));
    }

    /** 启用的配置（生成账号地址时用），顺序即拼装顺序 */
    public List<Map<String, Object>> listEnabled() {
        return jdbc.query("SELECT id, code, label, sort_no, enabled, kind, rule, remark " +
                "FROM lcms_addr_slot WHERE enabled = 1 ORDER BY sort_no, id", (rs, i) -> toMap(rs));
    }

    public Map<String, Object> findByCode(String code) {
        List<Map<String, Object>> list = jdbc.query(
                "SELECT id, code, label, sort_no, enabled, kind, rule, remark FROM lcms_addr_slot WHERE code = ?",
                (rs, i) -> toMap(rs), code);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 新增或更新一个按钮配置（按 code 唯一） */
    public int upsert(String code, String label, int sortNo, boolean enabled, String rule) {
        return jdbc.update("INSERT INTO lcms_addr_slot " +
                        "(code, label, sort_no, enabled, kind, rule, created_at, updated_at) " +
                        "VALUES (?, ?, ?, ?, 'random', ?, datetime('now','localtime'), datetime('now','localtime')) " +
                        "ON CONFLICT(code) DO UPDATE SET label=excluded.label, sort_no=excluded.sort_no, " +
                        "enabled=excluded.enabled, rule=excluded.rule, updated_at=excluded.updated_at",
                code, label, sortNo, enabled ? 1 : 0, rule);
    }

    public int deleteByCode(String code) {
        return jdbc.update("DELETE FROM lcms_addr_slot WHERE code = ?", code);
    }

    /**
     * 随机地址个数收敛：把 {@code rand(N+1)…} 置为**停用**（不删行）。
     *
     * <p>个数只控制「以后新生成地址时拼几段」，已生成账号的地址已快照在
     * {@code lcms_account.addr_codes} 上，不受影响。
     * 停用而不删除有两个好处：① 库里不会丢历史配置；② 启动时的种子不会再把
     * {@code rand2/rand3} 用默认规则补回来（那是「3 个全国随机里 2 个是杭州」的成因）。
     */
    public int disableRandomsBeyond(int count) {
        return jdbc.update("UPDATE lcms_addr_slot SET enabled = 0, " +
                "updated_at = datetime('now','localtime') WHERE code LIKE 'rand%' " +
                "AND CAST(SUBSTR(code, 5) AS INTEGER) > ?", count);
    }

    /** 当前**启用**的随机地址个数（code = randN 中 enabled = 1 的个数） */
    public int countEnabledRandoms() {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_addr_slot WHERE code LIKE 'rand%' AND enabled = 1",
                Integer.class);
        return c == null ? 0 : c;
    }
}
