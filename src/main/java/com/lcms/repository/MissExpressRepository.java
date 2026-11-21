package com.lcms.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 漏录快递（lcms_miss_express）：库管扫到但 lcms_order 里还没有的快递单号。
 * 创建时记产品与创建时间，更新时间留空；等跟单员补填快递单号后，由定时任务回填入库时间。
 */
@Repository
public class MissExpressRepository {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;

    public MissExpressRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean existsByExpressNo(String expressNo) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_miss_express WHERE express_no = ?", Integer.class, expressNo);
        return c != null && c > 0;
    }

    /** 记录一条漏单：创建时间=当前，更新时间先留空（可选带留证图） */
    public void insert(String expressNo, String product) {
        insert(expressNo, product, null);
    }

    /** 记录一条漏单 + 留证图文件名 */
    public void insert(String expressNo, String product, String image) {
        String now = LocalDateTime.now().format(FMT);
        jdbc.update(
                "INSERT INTO lcms_miss_express (express_no, product_name, image, created_at, updated_at) VALUES (?, ?, ?, ?, NULL)",
                expressNo, product, image, now);
    }

    /** 还没匹配上的漏单（updated_at 为空）：id / express_no / product_name / image */
    public java.util.List<java.util.Map<String, Object>> findUnmatched() {
        return jdbc.queryForList(
                "SELECT id, express_no, product_name, image FROM lcms_miss_express WHERE updated_at IS NULL ORDER BY id");
    }

    /** 标记某条漏单已匹配（updated_at = 入库时间）；已标记过的不重复写 */
    public int markMatched(Long id, String matchedAt) {
        return jdbc.update(
                "UPDATE lcms_miss_express SET updated_at = ? WHERE id = ? AND updated_at IS NULL",
                matchedAt, id);
    }

    // ==================== 异常快递页（管理界面） ====================

    /**
     * 全部漏单（按 id 倒序）；状态由 updated_at 是否为空推导，页面自己筛选/分页。
     *
     * <p>注意：不能用 {@code xxx AS camelCase} 别名 —— {@code ColumnMapRowMapper} 会把列名转小写，
     * 别名会变成 {@code expressno}。这里显式拼 map，保证前端拿到驼峰键。
     */
    public java.util.List<java.util.Map<String, Object>> listAll() {
        return jdbc.query(
                "SELECT id, express_no, product_name, image, created_at, updated_at FROM lcms_miss_express ORDER BY id DESC",
                (rs, i) -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("expressNo", rs.getString("express_no"));
                    m.put("productName", rs.getString("product_name"));
                    m.put("image", rs.getString("image"));
                    m.put("createdAt", rs.getString("created_at"));
                    m.put("updatedAt", rs.getString("updated_at"));
                    return m;
                });
    }

    /** 按快递单号取 id（保存时查重用，排除自己） */
    public Long findIdByExpressNo(String expressNo) {
        java.util.List<Long> list = jdbc.query("SELECT id FROM lcms_miss_express WHERE TRIM(express_no) = ?",
                (rs, i) -> rs.getLong(1), expressNo == null ? "" : expressNo.trim());
        return list.isEmpty() ? null : list.get(0);
    }

    /** 管理页修改：单号 / 产品 / 留证图（不动 created_at / updated_at） */
    public int update(Long id, String expressNo, String product, String image) {
        return jdbc.update(
                "UPDATE lcms_miss_express SET express_no = ?, product_name = ?, image = ? WHERE id = ?",
                expressNo, product, image == null || image.isEmpty() ? null : image, id);
    }

    /** 管理页删除一条 */
    public int deleteById(Long id) {
        return jdbc.update("DELETE FROM lcms_miss_express WHERE id = ?", id);
    }

    /** 按 id 取一条（删除前拿 image 文件名用）；不存在返回 null */
    public java.util.Map<String, Object> findById(Long id) {
        java.util.List<java.util.Map<String, Object>> list = jdbc.query(
                "SELECT id, express_no, product_name, image, created_at, updated_at FROM lcms_miss_express WHERE id = ?",
                (rs, i) -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("expressNo", rs.getString("express_no"));
                    m.put("productName", rs.getString("product_name"));
                    m.put("image", rs.getString("image"));
                    m.put("createdAt", rs.getString("created_at"));
                    m.put("updatedAt", rs.getString("updated_at"));
                    return m;
                }, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 还有几条异常快递在用这张图（删文件前判引用） */
    public int countByImage(String image) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_miss_express WHERE TRIM(image) = ?", Integer.class, image);
        return c == null ? 0 : c;
    }
}
