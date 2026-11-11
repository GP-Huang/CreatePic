package com.lcms.fudai;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 猛中福袋订单读写（JdbcTemplate）。表由 {@code LcmsSchema} 启动时创建。
 */
@Repository
public class FudaiRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<FudaiOrder> MAPPER = (rs, i) -> {
        FudaiOrder o = new FudaiOrder();
        o.setId(rs.getLong("id"));
        o.setPhoneNo(rs.getString("phone_no"));
        o.setOrderNo(rs.getString("order_no"));
        o.setExpressNo(rs.getString("express_no"));
        o.setProduct(rs.getString("product"));
        o.setPickupCode(rs.getString("pickup_code"));
        o.setOrderAddress(rs.getString("order_address"));
        o.setOrderTime(rs.getString("order_time"));
        int r = rs.getInt("is_rebate");
        o.setIsRebate(rs.wasNull() ? 0 : r);
        o.setFollowTime(rs.getString("follow_time"));
        o.setScanExpressNo(rs.getString("scan_express_no"));
        o.setPickedUp(rs.getString("picked_up"));
        o.setPickupTime(rs.getString("pickup_time"));
        return o;
    };

    public FudaiRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 全部订单（新的在前，id 倒序） */
    public List<FudaiOrder> findAll() {
        return jdbc.query("SELECT * FROM lcms_fudai_order ORDER BY id DESC", MAPPER);
    }

    public FudaiOrder findById(Long id) {
        List<FudaiOrder> list = jdbc.query("SELECT * FROM lcms_fudai_order WHERE id = ?", MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 订单号是否已存在 */
    public boolean existsOrderNo(String orderNo) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_fudai_order WHERE order_no = ?", Integer.class, orderNo);
        return c != null && c > 0;
    }

    /** 该手机编号在 {@code sinceTime}（含）之后下的最后一单；没有返回 null */
    public FudaiOrder findLatestByPhoneSince(String phoneNo, String sinceTime) {
        List<FudaiOrder> list = jdbc.query(
                "SELECT * FROM lcms_fudai_order WHERE phone_no = ? AND order_time >= ? " +
                        "ORDER BY order_time DESC LIMIT 1",
                MAPPER, phoneNo, sinceTime);
        return list.isEmpty() ? null : list.get(0);
    }

    public int insert(FudaiOrder o) {
        return jdbc.update(
                "INSERT INTO lcms_fudai_order (phone_no, order_no, express_no, product, pickup_code, " +
                        "order_address, order_time, is_rebate) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                o.getPhoneNo(), o.getOrderNo(), o.getExpressNo(), o.getProduct(), o.getPickupCode(),
                o.getOrderAddress(), o.getOrderTime(), o.getIsRebate() == null ? 0 : o.getIsRebate());
    }

    /** 按订单号取 id（insert 后回填用） */
    public Long findIdByOrderNo(String orderNo) {
        List<Long> list = jdbc.queryForList("SELECT id FROM lcms_fudai_order WHERE order_no = ?", Long.class, orderNo);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 快递单号是否已被别的单占用（跟单唯一校验，排除自身 id） */
    public Long findIdByExpressNoExcept(String expressNo, Long exceptId) {
        List<Long> list = jdbc.queryForList(
                "SELECT id FROM lcms_fudai_order WHERE express_no = ? AND id <> ?",
                Long.class, expressNo, exceptId);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 跟单：写快递单号 / 取件码 / 跟单信息保存时间 */
    public int updateFollow(Long id, String expressNo, String pickupCode, String followTime) {
        return jdbc.update(
                "UPDATE lcms_fudai_order SET express_no = ?, pickup_code = ?, follow_time = ? WHERE id = ?",
                expressNo, pickupCode, followTime, id);
    }
}
