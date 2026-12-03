package com.lcms.repository;

import com.lcms.model.WcAccount;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * WC 账号池读写。取号、可用性判定、账号编号写入。
 */
@Repository
public class WcAccountRepository {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;

    private static final RowMapper<WcAccount> MAPPER = (rs, i) -> {
        WcAccount a = new WcAccount();
        a.setId(rs.getLong("id"));
        a.setWechatNo(rs.getString("wechat_no"));
        a.setWechatPassword(rs.getString("wechat_password"));
        a.setA16Key(rs.getString("a16_key"));
        a.setPhone(rs.getString("phone"));
        a.setVerifyCode(rs.getString("verify_code"));
        a.setAvailable(rs.getString("available"));
        a.setUnavailableReason(rs.getString("unavailable_reason"));
        a.setUser(rs.getString("user"));
        a.setUseMethod(rs.getString("use_method"));
        a.setAccountNo(rs.getString("account_no"));
        a.setWechatSource(rs.getString("wechat_source"));
        a.setInsDate(rs.getString("ins_date"));
        a.setModDate(rs.getString("mod_date"));
        return a;
    };

    public WcAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<WcAccount> findAll() {
        return jdbc.query("SELECT * FROM lcms_wc_account ORDER BY id DESC", MAPPER);
    }

    public WcAccount findById(Long id) {
        List<WcAccount> list = jdbc.query("SELECT * FROM lcms_wc_account WHERE id = ?", MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 当前账号：优先 available 为空（待判定），否则 id 最大。 */
    public WcAccount findCurrent(String user) {
        List<WcAccount> pending = jdbc.query(
                "SELECT * FROM lcms_wc_account WHERE user = ? AND (available IS NULL OR available = '') ORDER BY id DESC",
                MAPPER, user);
        if (!pending.isEmpty()) {
            return pending.get(0);
        }
        List<WcAccount> all = jdbc.query(
                "SELECT * FROM lcms_wc_account WHERE user = ? ORDER BY id DESC", MAPPER, user);
        return all.isEmpty() ? null : all.get(0);
    }

    /** 原子取号：id 最小且 user 为空的账号写入 user。 */
    public int takeFirstFree(String user, String modDate) {
        return jdbc.update(
                "UPDATE lcms_wc_account SET user = ?, mod_date = ? " +
                        "WHERE (user IS NULL OR user = '') AND id = " +
                        "(SELECT id FROM lcms_wc_account WHERE user IS NULL OR user = '' ORDER BY id LIMIT 1)",
                user, modDate);
    }

    public int markAvailable(Long id, String available, String reason, String useMethod) {
        return jdbc.update(
                "UPDATE lcms_wc_account SET available=?, unavailable_reason=?, use_method=?, mod_date=? WHERE id=?",
                available, reason, useMethod, LocalDateTime.now().format(FMT), id);
    }

    public int updateAccountNo(Long id, String accountNo) {
        return jdbc.update("UPDATE lcms_wc_account SET account_no=?, mod_date=? WHERE id=?",
                accountNo, LocalDateTime.now().format(FMT), id);
    }

    /**
     * 写账号编号（幂等：只在为空时写，已有编号不覆盖，可重复调用）。
     * <p>与 LCMS 的 {@code AccountRepository.updateAccountNoIfBlank} 同口径。</p>
     */
    public int updateAccountNoIfBlank(Long id, String accountNo) {
        return jdbc.update("UPDATE lcms_wc_account SET account_no=?, mod_date=? " +
                        "WHERE id=? AND (account_no IS NULL OR TRIM(account_no) = '')",
                accountNo, LocalDateTime.now().format(FMT), id);
    }

    /**
     * 该人员代号已用的最大编号序号（<b>全局统计，不按 user 过滤</b>）：只统计
     * {@code account_no = code + 纯数字} 的行。口径与 LCMS 的 {@code AccountRepository.maxSeqByCode} 一致。
     *
     * <p>为何必须全局：{@code account_no} 上有<b>全局唯一索引</b>
     * {@code idx_lcms_wc_account_account_no}，账号被释放后会由别的房间重新取走、编号跟着人走；
     * 按 {@code user} 统计会重新算出<b>已经用过</b>的编号 → 撞唯一索引 → 编号写不进去。</p>
     *
     * <p>用 MAX 而不是 COUNT：不可用 / 已删除的账号不参与计数时，用 COUNT 会让序号回退，同样撞唯一索引。</p>
     */
    public int maxSeqByCode(String code) {
        if (code == null || code.isBlank()) {
            return 0;
        }
        String c = code.trim();
        Integer max = jdbc.queryForObject(
                "SELECT IFNULL(MAX(CAST(SUBSTR(TRIM(account_no), ?) AS INTEGER)), 0) FROM lcms_wc_account " +
                        "WHERE TRIM(account_no) LIKE ? AND SUBSTR(TRIM(account_no), ?) GLOB '[0-9]*'",
                Integer.class, c.length() + 1, c + "%", c.length() + 1);
        return max == null ? 0 : max;
    }

    public int countValidByUser(String user) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_wc_account WHERE user = ? AND available = '1'", Integer.class, user);
        return c == null ? 0 : c;
    }

    public int count() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_wc_account", Integer.class);
        return c == null ? 0 : c;
    }

    public int insert(WcAccount a) {
        String ins = a.getInsDate();
        if (ins == null || ins.isBlank()) {
            ins = LocalDateTime.now().format(FMT);
        }
        return jdbc.update(
                "INSERT INTO lcms_wc_account (wechat_no, wechat_password, a16_key, phone, verify_code, " +
                        "available, unavailable_reason, user, use_method, account_no, wechat_source, ins_date) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                a.getWechatNo(), a.getWechatPassword(), a.getA16Key(), a.getPhone(), a.getVerifyCode(),
                a.getAvailable(), a.getUnavailableReason(), a.getUser(), a.getUseMethod(), a.getAccountNo(),
                a.getWechatSource(), ins);
    }

    public int update(WcAccount a) {
        return jdbc.update(
                "UPDATE lcms_wc_account SET wechat_no=?, wechat_password=?, a16_key=?, phone=?, verify_code=?, " +
                        "available=?, unavailable_reason=?, user=?, use_method=?, account_no=?, wechat_source=?, " +
                        "mod_date=? WHERE id=?",
                a.getWechatNo(), a.getWechatPassword(), a.getA16Key(), a.getPhone(), a.getVerifyCode(),
                a.getAvailable(), a.getUnavailableReason(), a.getUser(), a.getUseMethod(), a.getAccountNo(),
                a.getWechatSource(), LocalDateTime.now().format(FMT), a.getId());
    }

    public int delete(Long id) {
        return jdbc.update("DELETE FROM lcms_wc_account WHERE id = ?", id);
    }

    public WcAccount findByWechatNo(String wechatNo) {
        List<WcAccount> list = jdbc.query(
                "SELECT * FROM lcms_wc_account WHERE wechat_no = ? ORDER BY id DESC", MAPPER, wechatNo);
        return list.isEmpty() ? null : list.get(0);
    }

    public WcAccount findByAccountNo(String accountNo) {
        List<WcAccount> list = jdbc.query(
                "SELECT * FROM lcms_wc_account WHERE account_no = ?", MAPPER, accountNo);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 新增后取回刚写入的 id（微信号可为空，不能再靠 findByWechatNo 定位）。 */
    public Long findLatestId() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM lcms_wc_account ORDER BY id DESC LIMIT 1", Long.class);
        return ids.isEmpty() ? null : ids.get(0);
    }
}
