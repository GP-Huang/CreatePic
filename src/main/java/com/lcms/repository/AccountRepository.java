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

    /**
     * 原子取号：选 id 最小、user 为空**且未判定可用性**的账号，写入 user。
     *
     * <p><b>必须排除 available 已判定的账号</b>（'0' 不可用 / '1' 可用 / 历史中文值）：
     * 否则会把「没券 / 暂时封存」的账号分配给房间；而且这种账号进不了
     * {@code findCurrent} 的「待判定」分支，取号页会一直停在上一个已完成的账号上
     * （表现为「提示取号成功但页面没变」），同时账号被静默消耗。</p>
     *
     * @return 本次分配到的账号 id；{@code null} 表示没有可用账号
     */
    public Long takeFirstFree(String user, String now) {
        // 候选按 id 升序，逐个「带条件 UPDATE」抢占（并发下同一条只有一个能抢到）
        List<Long> cands = jdbc.queryForList(
                "SELECT id FROM lcms_account " +
                        "WHERE (user IS NULL OR TRIM(user) = '') " +
                        "  AND (available IS NULL OR TRIM(available) = '') " +
                        "ORDER BY id LIMIT 10", Long.class);
        for (Long id : cands) {
            int n = jdbc.update(
                    "UPDATE lcms_account SET user = ?, mod_date = ? " +
                            "WHERE id = ? AND (user IS NULL OR TRIM(user) = '')",
                    user, now, id);
            if (n > 0) {
                return id;
            }
        }
        return null;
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

    /** 封存后的「使用人」占位值：不是真实房间，取号/搜索靠 user 为空筛选，天然把封存号排除在外 */
    public static final String SEALED_USER = "SystemAdmin";
    /** 封存原因文案（列表按它显示 🔒） */
    public static final String SEALED_REASON = "暂时封存";

    /**
     * 暂时封存：{@code available='0'} + 原因「暂时封存」+ {@code user='SystemAdmin'}。
     *
     * <p>{@code user} 非空后账号自动离开空闲池（{@code takeFirstFree} / {@code searchFree} 只认 user 为空），
     * 且 {@code backfillAccountNo} 因 available=0 也会跳过它。</p>
     */
    public int seal(Long id) {
        return jdbc.update("UPDATE lcms_account SET available='0', unavailable_reason=?, user=?, mod_date=? WHERE id=?",
                SEALED_REASON, SEALED_USER, LocalDateTime.now().format(FMT), id);
    }

    /** 解封：回到「刚导入」的样子（可用性/原因/截图置空、使用人清空 → 重新进入空闲池） */
    public int unseal(Long id) {
        return jdbc.update("UPDATE lcms_account SET available=NULL, unavailable_reason=NULL, " +
                        "unavailable_image=NULL, user=NULL, mod_date=? WHERE id=?",
                LocalDateTime.now().format(FMT), id);
    }

    /**
     * 该账号是否已有订单。
     * <p>有单的账号不能退回账号池（{@code user} 置空）：跟单页是按 {@code lcms_account.user = 下单员简称}
     * 过滤的，一旦置空，该账号下的订单在跟单页三个 Tab 和搜索里都会消失。</p>
     */
    public boolean hasOrders(Long id) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_order WHERE account_id = ?", Integer.class, id);
        return c != null && c > 0;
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

    /**
     * 写账号编号（幂等：只在为空时写，已有编号不覆盖，可重复调用）。
     * <p>编号规则：人员代号 + 全局已用最大序号 + 1，见 {@link #maxSeqByCode}。</p>
     */
    public int updateAccountNoIfBlank(Long id, String accountNo) {
        return jdbc.update("UPDATE lcms_account SET account_no=?, mod_date=? " +
                        "WHERE id=? AND (account_no IS NULL OR TRIM(account_no) = '')",
                accountNo, LocalDateTime.now().format(FMT), id);
    }

    /**
     * 该人员代号已用的最大编号序号（<b>全局统计，不按房间过滤</b>）：只统计
     * {@code account_no = code + 纯数字} 的行。
     *
     * <p>为什么必须全局：{@code account_no} 上有<b>全局唯一索引</b>
     * {@code idx_lcms_account_account_no}，而 {@code release()} 只清 {@code user}、保留编号，
     * 账号会被别的房间重新取走。若按 {@code user} 统计，旧房间就「看不见」这个号，
     * 会重新算出<b>已经用过</b>的编号 → 撞唯一索引 → 编号写不进去。
     * 2026-11-30 的 528/530「有订单却没编号」就是这条导致的。</p>
     *
     * <p>用 MAX 而不是 COUNT：不可用 / 待判定 / 已删除的账号不参与计数时，
     * 用 COUNT 会让序号回退，同样撞唯一索引。</p>
     */
    public int maxSeqByCode(String code) {
        if (code == null || code.isBlank()) {
            return 0;
        }
        String c = code.trim();
        Integer max = jdbc.queryForObject(
                "SELECT IFNULL(MAX(CAST(SUBSTR(TRIM(account_no), ?) AS INTEGER)), 0) FROM lcms_account " +
                        "WHERE TRIM(account_no) LIKE ? AND SUBSTR(TRIM(account_no), ?) GLOB '[0-9]*'",
                Integer.class, c.length() + 1, c + "%", c.length() + 1);
        return max == null ? 0 : max;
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
