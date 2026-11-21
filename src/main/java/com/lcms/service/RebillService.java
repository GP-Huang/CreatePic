package com.lcms.service;

import com.database.shangcheng.OrderRecord;
import com.database.shangcheng.OrderRecordRepository;
import com.lcms.model.Account;
import com.lcms.model.Order;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.OrderRepository;
import com.lcms.repository.RebillRepository;
import com.lcms.repository.StatusRepository;
import com.shangcheng.service.ReportService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员改单：删除指定账号的订单（搬到 *_delete 备份表）→ 重新报单。
 * 60 分钟内没有提交新报单则自动还原（定时任务扫描）。
 */
@Service
public class RebillService {

    private static final Logger log = LogManager.getLogger(RebillService.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 草稿有效期（分钟） */
    public static final int EXPIRE_MINUTES = 60;

    private static final String STATUS_FOLLOWED = "已跟单";
    private static final String STATUS_DIRECT = "直下商品";
    private static final String STATUS_MALL = "商城下单";

    private final RebillRepository repo;
    private final RebillPendingStore store;
    private final OrderRepository orderRepository;
    private final OrderRecordRepository orderRecordRepository;
    private final ReportService reportService;
    private final StatusRepository statusRepository;
    private final AccountRepository accountRepository;
    private final TakeAddressService takeAddressService;

    public RebillService(RebillRepository repo, RebillPendingStore store,
                         OrderRepository orderRepository, OrderRecordRepository orderRecordRepository,
                         ReportService reportService, StatusRepository statusRepository,
                         AccountRepository accountRepository, TakeAddressService takeAddressService) {
        this.repo = repo;
        this.store = store;
        this.orderRepository = orderRepository;
        this.orderRecordRepository = orderRecordRepository;
        this.reportService = reportService;
        this.statusRepository = statusRepository;
        this.accountRepository = accountRepository;
        this.takeAddressService = takeAddressService;
    }

    public List<Map<String, Object>> findAccounts(String q) {
        return repo.findAccounts(q);
    }

    /** 账号详情 + 已提交订单 + 已提交报单记录 + 是否有进行中的改单 */
    public Map<String, Object> detail(Long accountId) {
        Map<String, Object> account = repo.findAccount(accountId);
        if (account == null) {
            throw new IllegalArgumentException("账号不存在");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("account", account);
        m.put("orders", repo.listOrders(accountId));
        m.put("records", repo.listRecords(accountId));
        m.put("pending", store.find(accountId));
        return m;
    }

    /**
     * 本次改单被删掉的订单（「＋ 用原订单填入」用），按单号可以取回原状态 / 原产品 / 原地址 / 原下单时间。
     * 没有进行中的改单（已提交 / 已撤销 / 已过期）一律抛业务异常，避免读到上一批备份。
     */
    public List<Map<String, Object>> backupOrders(Long accountId) {
        Map<String, Object> pending = store.find(accountId);
        if (pending == null) {
            throw new IllegalArgumentException("改单已结束或已过期，请重新点「更改报单」");
        }
        String deletedAt = str(pending.get("deletedAt"));
        if (deletedAt == null || deletedAt.isBlank()) {
            return List.of();
        }
        return repo.listBackupOrders(deletedAt);
    }

    /** ① 删除并备份：把该账号的 lcms_order / order_record 搬到 *_delete，然后真删 */
    public Map<String, Object> start(Long accountId) {
        Map<String, Object> account = repo.findAccount(accountId);
        if (account == null) {
            throw new IllegalArgumentException("账号不存在");
        }
        Map<String, Object> exist = store.find(accountId);
        if (exist != null) {
            throw new IllegalArgumentException("该账号正在改单中，到期时间：" + exist.get("expireAt"));
        }
        String deletedAt = LocalDateTime.now().format(FMT);
        int orders = repo.backupOrders(accountId, deletedAt);
        int records = repo.backupRecords(accountId, deletedAt);
        if (orders > 0) {
            repo.deleteOrders(accountId);
        }
        if (records > 0) {
            repo.deleteRecords(accountId);
        }
        LocalDateTime expireAt = LocalDateTime.now().plusMinutes(EXPIRE_MINUTES);
        store.put(accountId, str(account.get("user")), str(account.get("accountNo")), deletedAt, expireAt);
        log.info("改单开始：accountId={} accountNo={} 备份订单{}条 报单记录{}条 deletedAt={} 到期={}",
                accountId, account.get("accountNo"), orders, records, deletedAt, expireAt.format(FMT));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accountId", accountId);
        m.put("deletedAt", deletedAt);
        m.put("expireAt", expireAt.format(FMT));
        m.put("orderCount", orders);
        m.put("recordCount", records);
        return m;
    }

    /** ② 报单预查（与取号页同一个 ReportService） */
    public Map<String, Object> preview(String orderNo) {
        String no = validateOrderNo(orderNo);
        if (orderRepository.existsByOrderNo(no)) {
            throw new IllegalArgumentException("订单号 " + no + " 已被填写，请勿重复");
        }
        OrderRecord r = reportService.report(no);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderNo", no);
        if (r == null) {
            m.put("followed", false);
            return m;
        }
        m.put("followed", true);
        m.put("market", r.getMarket());
        m.put("productName", r.getProductName());
        m.put("shopName", r.getShopName());
        m.put("commission", r.getCommission());
        return m;
    }

    /** ③ 提交新报单（真正落库），成功后结束改单草稿 */
    public Map<String, Object> save(Long accountId, String payer, List<Map<String, Object>> orderRows) {
        Map<String, Object> account = repo.findAccount(accountId);
        if (account == null) {
            throw new IllegalArgumentException("账号不存在");
        }
        Map<String, Object> pending = store.find(accountId);
        if (pending == null) {
            throw new IllegalArgumentException("改单已结束或已过期，请重新点「更改报单」");
        }
        if (orderRows == null || orderRows.isEmpty()) {
            throw new IllegalArgumentException("请至少填写一个订单号");
        }
        String user = str(account.get("user"));
        String payerValue = "self".equals(payer) ? user : "hgp";

        List<String> normalized = new ArrayList<>();
        for (Map<String, Object> raw : orderRows) {
            String no = validateOrderNo(str(raw, "orderNo"));
            if (normalized.contains(no)) {
                throw new IllegalArgumentException("订单号 " + no + " 重复");
            }
            normalized.add(no);
        }
        for (String no : normalized) {
            if (orderRepository.existsByOrderNo(no)) {
                throw new IllegalArgumentException("订单号 " + no + " 已被填写，无法保存");
            }
        }

        // 改单前的订单快照：同单号直接沿用原收货地址/原下单时间；
        // 同批新单号（换号重报）沿用该批最早的下单时间，避免被 insert() 补成 now 后跟单时间门槛重新计时。
        List<Map<String, Object>> backupList = repo.listBackupOrders(str(pending.get("deletedAt")));
        Map<String, Map<String, Object>> backupByNo = new LinkedHashMap<>();
        String earliestOrderTime = null;
        for (Map<String, Object> b : backupList) {
            String bNo = str(b.get("orderNo"));
            if (bNo != null && !bNo.isBlank()) {
                backupByNo.putIfAbsent(bNo, b);
            }
            String bTime = str(b.get("orderTime"));
            if (bTime != null && !bTime.isBlank()
                    && (earliestOrderTime == null || bTime.compareTo(earliestOrderTime) < 0)) {
                earliestOrderTime = bTime;
            }
        }
        Account accountEntity = null;
        String fallbackAddress = null;

        String now = LocalDateTime.now().format(FMT);
        List<Map<String, Object>> results = new ArrayList<>();
        for (int i = 0; i < normalized.size(); i++) {
            String no = normalized.get(i);
            Map<String, Object> src = orderRows.get(i);
            Map<String, Object> backup = backupByNo.get(no);
            String orderAddress = backup == null ? null : str(backup.get("orderAddress"));
            String orderAddrCodes = backup == null ? null : str(backup.get("addrCodes"));
            if (orderAddress == null || orderAddress.isBlank()) {
                if (fallbackAddress == null) {
                    if (accountEntity == null) {
                        accountEntity = accountRepository.findById(accountId);
                    }
                    fallbackAddress = takeAddressService.ensure(accountEntity);
                }
                orderAddress = fallbackAddress;
                orderAddrCodes = accountEntity == null ? null : accountEntity.getAddrCodes();
            }
            String orderTime = backup == null ? null : str(backup.get("orderTime"));
            if (orderTime == null || orderTime.isBlank()) {
                orderTime = earliestOrderTime;
            }
            if (orderAddress != null && orderAddress.isBlank()) {
                orderAddress = null;   // 兜底：取不到地址时保持 NULL，与历史数据一致
            }

            OrderRecord r = reportService.report(no);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderNo", no);
            if (r != null) {
                r.setAccountId(accountId);
                r.setCreatedAt(now);
                r.setUpdatedAt(now);
                orderRecordRepository.upsert(r);
                insertOrder(accountId, no, STATUS_FOLLOWED, r.getMarket(), r.getProductName(),
                        user, payerValue, r.getPayAmount(), r.getCommission(), r.getCommissionRate(),
                        orderAddress, orderAddrCodes, orderTime);
                row.put("status", STATUS_FOLLOWED);
                row.put("product", r.getProductName());
            } else {
                String chosen = str(src, "status");
                String product = str(src, "product");
                if (!STATUS_DIRECT.equals(chosen) && !STATUS_MALL.equals(chosen)) {
                    throw new IllegalArgumentException("订单号 " + no + " 跟单失败，请选择状态（直下商品/商城下单）");
                }
                if (product == null || product.isBlank()) {
                    throw new IllegalArgumentException("订单号 " + no + " 跟单失败，请填写产品");
                }
                // 价格（选填）→ lcms_order.pay_amount，与取号页同一个口径；不填则留空
                Double price = parsePrice(str(src, "payAmount"), no);
                insertOrder(accountId, no, chosen, null, product, user, payerValue, price, null, null,
                        orderAddress, orderAddrCodes, orderTime);
                row.put("status", chosen);
                row.put("product", product);
                if (price != null) {
                    row.put("price", price);
                }
            }
            results.add(row);
        }
        store.remove(accountId);
        log.info("改单完成：accountId={} 本次{}单（原订单已删除并重新报单）", accountId, results.size());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accountId", accountId);
        m.put("payer", payerValue);
        m.put("orders", results);
        return m;
    }

    /** ④ 撤销改单：把备份数据还原回原表 */
    public Map<String, Object> cancel(Long accountId) {
        Map<String, Object> pending = store.find(accountId);
        if (pending == null) {
            throw new IllegalArgumentException("没有进行中的改单");
        }
        return restore(accountId, str(pending.get("deletedAt")), "手动撤销");
    }

    /** 心跳续期 */
    public Map<String, Object> ping(Long accountId) {
        Map<String, Object> pending = store.find(accountId);
        if (pending == null) {
            throw new IllegalArgumentException("改单已结束或已过期");
        }
        LocalDateTime expireAt = LocalDateTime.now().plusMinutes(EXPIRE_MINUTES);
        store.touch(accountId, expireAt);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("expireAt", expireAt.format(FMT));
        return m;
    }

    /** 定时任务：把过期草稿全部还原 */
    public void restoreExpired() {
        List<Map<String, Object>> list = store.expired(LocalDateTime.now());
        for (Map<String, Object> p : list) {
            try {
                Object idObj = p.get("accountId");
                Long accountId = idObj == null ? null : Long.valueOf(idObj.toString());
                if (accountId == null) {
                    continue;
                }
                restore(accountId, str(p.get("deletedAt")), "超时未提交");
            } catch (Exception e) {
                log.warn("改单超时还原失败：{} {}", p, e.getMessage());
            }
        }
    }

    private Map<String, Object> restore(Long accountId, String deletedAt, String reason) {
        int records = repo.restoreRecords(deletedAt);
        int orders = repo.restoreOrders(deletedAt);
        int backedOrders = repo.countBackupOrders(deletedAt);
        store.remove(accountId);
        log.info("改单还原（{}）：accountId={} 还原订单{}条 报单记录{}条（备份共{}条，撞号跳过{}条）",
                reason, accountId, orders, records, backedOrders, backedOrders - orders);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accountId", accountId);
        m.put("reason", reason);
        m.put("restoredOrders", orders);
        m.put("restoredRecords", records);
        m.put("skipped", Math.max(0, backedOrders - orders));
        return m;
    }

    private void insertOrder(Long accountId, String orderNo, String status, String followSystem,
                             String product, String follower, String payer,
                             Double payAmount, Double commission, Double commissionRate,
                             String orderAddress, String addrCodes, String orderTime) {
        Long statusId = statusRepository.findIdByName(status);
        if (statusId == null) {
            throw new IllegalArgumentException("跟单状态不存在：" + status);
        }
        Order o = new Order();
        o.setAccountId(accountId);
        o.setOrderNo(orderNo);
        o.setStatus(status);
        o.setStatusId(statusId.intValue());
        o.setFollowSystem(followSystem);
        o.setProduct(product);
        o.setFollower(follower);
        o.setPayer(payer);
        o.setOrderAddress(orderAddress);
        o.setAddrCodes(addrCodes);
        o.setOrderTime(orderTime);   // 为空时 OrderRepository.insert 自动补 now
        if (payAmount != null) {
            o.setPayAmount(String.valueOf(payAmount));
        }
        if (commission != null) {
            o.setRebateAmount(String.valueOf(commission));
        }
        if (commissionRate != null) {
            o.setRebateRate(String.valueOf(commissionRate));
        }
        orderRepository.insert(o);
    }

    /** 价格（选填）：空 → null；非法/负数 → 抛错。允许带全角/半角人民币符号（与取号页同一口径） */
    private static Double parsePrice(String raw, String orderNo) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replace("¥", "").replace("￥", "").replace(",", "").trim();
        try {
            double v = Double.parseDouble(s);
            if (v < 0) {
                throw new IllegalArgumentException("订单号 " + orderNo + " 的价格不能为负数");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("订单号 " + orderNo + " 的价格格式不正确：" + raw);
        }
    }

    private String validateOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            throw new IllegalArgumentException("订单号不能为空");
        }
        String s = orderNo.trim();
        if (!s.matches("\\d{10,21}")) {
            throw new IllegalArgumentException("订单号需为 10~21 位纯数字：" + s);
        }
        return s;
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v == null ? null : v.toString().trim();
    }

    private static String str(Object v) {
        return v == null ? null : v.toString().trim();
    }
}
