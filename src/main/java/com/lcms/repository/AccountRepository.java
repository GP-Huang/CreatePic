package com.lcms.repository;

import com.lcms.model.Account;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 账号表读写（JdbcTemplate）。
 */
@Repository
public class AccountRepository {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;

    private static final RowMapper<Account> MAPPER = (rs, i) -> {
        Account a = new Account();
        a.setId(rs.getLong("id"));
        a.setDouyinNo(rs.getString("douyin_no"));
        a.setPhone(rs.getString("phone"));
        a.setEmail(rs.getString("email"));
        a.setVerifyLink(rs.getString("verify_link"));
        a.setPassword(rs.getString("password"));
        a.setUser(rs.getString("user"));
        a.setTeenPassword(rs.getString("teen_password"));
        a.setAvailable(rs.getString("available"));
        a.setUnavailableReason(rs.getString("unavailable_reason"));
        a.setUnavailableImage(rs.getString("unavailable_image"));
        a.setAccountSource(rs.getString("account_source"));
        a.setAccountNo(rs.getString("account_no"));
        a.setLoginMethod(rs.getString("login_method"));
        a.setTakeAddress(rs.getString("take_address"));
        a.setAddrCodes(rs.getString("addr_codes"));
        a.setInsDate(rs.getString("ins_date"));
        a.setModDate(rs.getString("mod_date"));
        return a;
    };

    public AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Account> findAll(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return jdbc.query("SELECT * FROM lcms_account ORDER BY id DESC", MAPPER);
        }
        String like = "%" + keyword.trim() + "%";
        return jdbc.query("SELECT * FROM lcms_account WHERE douyin_no LIKE ? OR phone LIKE ? " +
                        "OR email LIKE ? OR user LIKE ? ORDER BY id DESC",
                MAPPER, like, like, like, like);
    }

    public Account findById(Long id) {
        List<Account> list = jdbc.query("SELECT * FROM lcms_account WHERE id = ?", MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 按账号编号取账号（一个编号只应命中一条，取 id 最大的容错） */
    public Account findByAccountNo(String accountNo) {
        if (accountNo == null || accountNo.trim().isEmpty()) {
            return null;
        }
        List<Account> list = jdbc.query(
                "SELECT * FROM lcms_account WHERE TRIM(account_no) = ? ORDER BY id DESC",
                MAPPER, accountNo.trim());
        return list.isEmpty() ? null : list.get(0);
    }

    public int insert(Account a) {
        return jdbc.update(
                "INSERT INTO lcms_account (douyin_no, phone, email, verify_link, password, login_method, user, " +
                        "teen_password, available, unavailable_reason, unavailable_image, account_source, " +
                        "ins_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                a.getDouyinNo(), a.getPhone(), a.getEmail(), a.getVerifyLink(), a.getPassword(),
                a.getLoginMethod(), a.getUser(), a.getTeenPassword(), a.getAvailable(),
                a.getUnavailableReason(), a.getUnavailableImage(), a.getAccountSource(),
                LocalDateTime.now().format(FMT));
    }

    public int update(Account a) {
        return jdbc.update(
                "UPDATE lcms_account SET douyin_no=?, phone=?, email=?, verify_link=?, password=?, " +
                        "login_method=?, user=?, teen_password=?, available=?, unavailable_reason=?, " +
                        "unavailable_image=?, account_source=?, mod_date=? WHERE id=?",
                a.getDouyinNo(), a.getPhone(), a.getEmail(), a.getVerifyLink(), a.getPassword(),
                a.getLoginMethod(), a.getUser(), a.getTeenPassword(), a.getAvailable(),
                a.getUnavailableReason(), a.getUnavailableImage(), a.getAccountSource(),
                LocalDateTime.now().format(FMT), a.getId());
    }

    public int delete(Long id) {
        return jdbc.update("DELETE FROM lcms_account WHERE id = ?", id);
    }

    public int count() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_account", Integer.class);
        return c == null ? 0 : c;
    }

    /** 当前账号：优先「user=房间 且 available 为空」的 id 最大者，否则该 user 的 id 最大者 */
    public Account findCurrent(String user) {
        List<Account> list = jdbc.query(
                "SELECT * FROM lcms_account WHERE user = ? AND (available IS NULL OR TRIM(available) = '') " +
                        "ORDER BY id DESC", MAPPER, user);
        if (!list.isEmpty()) {
            return list.get(0);
        }
        List<Account> any = jdbc.query(
                "SELECT * FROM lcms_account WHERE user = ? ORDER BY id DESC", MAPPER, user);
        return any.isEmpty() ? null : any.get(0);
    }

    /** 原子取号：选 id 最小且 user 为空的账号，写入 user */
    public int takeFirstFree(String user, String now) {
        return jdbc.update(
                "UPDATE lcms_account SET user = ?, mod_date = ? WHERE id = (" +
                        "SELECT id FROM lcms_account WHERE user IS NULL OR TRIM(user) = '' ORDER BY id LIMIT 1)",
                user, now);
    }

    /** 用户主动搜索：模糊匹配空闲账号（user 为空）的抖音号 / 手机号 / 邮箱号，最多 20 条 */
    public List<Account> searchFree(String keyword) {
        String like = "%" + keyword.trim() + "%";
        return jdbc.query(
                "SELECT * FROM lcms_account WHERE (user IS NULL OR TRIM(user) = '') AND (" +
                        "douyin_no LIKE ? OR phone LIKE ? OR email LIKE ?) " +
                        "ORDER BY id LIMIT 20",
                MAPPER, like, like, like);
    }

    /** 该使用人（= 房间号）待判定账号（available 为空） */
    public List<Account> findPendingByUser(String user) {
        return jdbc.query(
                "SELECT * FROM lcms_account WHERE user = ? AND (available IS NULL OR TRIM(available) = '')",
                MAPPER, user);
    }

    /** 主动使用账号：仅当 user 为空时写入（一次性分配），并把可用性判定重置为「待判定」 */
    public int assignTo(Long id, String user) {
        return jdbc.update(
                "UPDATE lcms_account SET user = ?, available = NULL, unavailable_reason = NULL, " +
                        "unavailable_image = NULL, mod_date = ? WHERE id = ? AND (user IS NULL OR TRIM(user) = '')",
                user, LocalDateTime.now().format(FMT), id);
    }

    /** 释放账号回到账号池（取号切换时把本房间未判定的账号退回，user 置空） */
    public int release(Long id) {
        return jdbc.update("UPDATE lcms_account SET user = NULL, mod_date = ? WHERE id = ?",
                LocalDateTime.now().format(FMT), id);
    }

    /** 写可用性判定（available=1 可用 / 0 不可用，含原因与截图） */
    public int markAvailable(Long id, String available, String unavailableReason, String unavailableImage) {
        return jdbc.update(
                "UPDATE lcms_account SET available=?, unavailable_reason=?, unavailable_image=?, mod_date=? " +
                        "WHERE id=?",
                available, unavailableReason, unavailableImage, LocalDateTime.now().format(FMT), id);
    }

    /** 补写抖音号（客户取号时账号缺抖音号则手动补录） */
    public int updateDouyinNo(Long id, String douyinNo) {
        return jdbc.update("UPDATE lcms_account SET douyin_no=?, mod_date=? WHERE id=?",
                douyinNo, LocalDateTime.now().format(FMT), id);
    }

    /** 该使用人（= 房间号）有效账号数量（available=1）。 */
    public int countValidByUser(String user) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_account WHERE user = ? AND available = '1'", Integer.class, user);
        return c == null ? 0 : c;
    }

    /** 写账号编号（取号保存成功后）。 */
    public int updateAccountNo(Long id, String accountNo) {
        return jdbc.update("UPDATE lcms_account SET account_no=?, mod_date=? WHERE id=?",
                accountNo, LocalDateTime.now().format(FMT), id);
    }

    /** 写取号地址：只在为空时写入（首次生成后永久固定，刷新/换回该号都不再变）。 */
    public int fillTakeAddress(Long id, String takeAddress) {
        return jdbc.update("UPDATE lcms_account SET take_address=?, mod_date=? " +
                        "WHERE id=? AND (take_address IS NULL OR TRIM(take_address) = '')",
                takeAddress, LocalDateTime.now().format(FMT), id);
    }

    /**
     * 写取号地址 + 段编号清单（同一次 UPDATE，两列严格对应；同样只在地址为空时写入）。
     * 地址与编号必须同时落库，否则页面无法按编号定位「小区地址」等段。
     */
    public int fillTakeAddressAndCodes(Long id, String takeAddress, String addrCodes) {
        return jdbc.update("UPDATE lcms_account SET take_address=?, addr_codes=?, mod_date=? " +
                        "WHERE id=? AND (take_address IS NULL OR TRIM(take_address) = '')",
                takeAddress, addrCodes, LocalDateTime.now().format(FMT), id);
    }
}
