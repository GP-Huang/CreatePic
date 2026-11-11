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
}
