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
