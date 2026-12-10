package com.shangcheng.dxt.controller;

import com.database.shangcheng.Shop;
import com.database.shangcheng.ShopRepository;
import com.github.stuxuhai.jpinyin.PinyinHelper;
import com.zzz.RoomStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对外（房间 zzz 页面）读取对外展示店铺。
 * 只有房间开启了 showMerchant 才返回；最外层 /zzz/ 恒不返回。
 * 已过期的店铺在 SQL 里已过滤（ShopRepository.findAll）。
 */
@RestController
public class ShopPublicController {

    /** 商城页支持的商城标识（顺序与 merchant.html 的 tab 一致） */
    private static final String[] MARKETS = {"dxt", "fsg", "zds", "bps"};

    /** expireTime 现有格式：DXT/FSG/ZDS 是 "yyyy-MM-dd HH:mm"，BPS 是 "yyyy-MM-dd HH:mm:ss"，都兼容 */
    private static final String[] EXPIRE_PATTERNS = {
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd HH"
    };
    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final RoomStore roomStore;
    private final ShopRepository shopRepository;

    public ShopPublicController(RoomStore roomStore, ShopRepository shopRepository) {
        this.roomStore = roomStore;
        this.shopRepository = shopRepository;
    }

    @GetMapping("/api/zzz/shops")
    public Map<String, Object> outer() {
        return disabled();
    }

    @GetMapping("/{room}/api/zzz/shops")
    public Map<String, Object> room(@PathVariable String room) {
        if (!roomStore.exists(room) || !roomStore.showMerchant(room)) {
            return disabled();
        }
        // 各商城显隐（房间管理页 lcms/roomctrl.html 可逐个开关；关闭的商城其店铺不返回）
        Map<String, Object> malls = new LinkedHashMap<>();
        for (String market : MARKETS) {
            malls.put(market, roomStore.showMall(room, market));
        }
        Map<String, String> initialCache = new HashMap<>();
        // 同商城同店名只输出一条（ZDS 同名直播间多商品会有多行）：
        // 先比佣金率（高的优先），佣金相同再比失效时间（晚的优先），还相同取 id 最大；
        // 佣金缺失 / expireTime 为空或无法解析的一律排最后（解析失败不抛异常，接口照常返回）。
        List<Shop> all = shopRepository.findAll();
        Map<String, Shop> bestByKey = new LinkedHashMap<>();
        for (Shop s : all) {
            String key = shopKey(s);
            Shop cur = bestByKey.get(key);
            if (cur == null) {
                bestByKey.put(key, s);
                continue;
            }
            if (comparePick(s, cur) > 0) {
                bestByKey.put(key, s);
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Shop s : all) {
            Shop keep = bestByKey.get(shopKey(s));
            if (keep != null && keep != s) {
                continue;   // 同店名的其它行不输出（all 里每行是独立实例，引用比较即可）
            }
            String market = s.getMarket() == null || s.getMarket().isBlank() ? "dxt" : s.getMarket().trim();
            if (Boolean.FALSE.equals(malls.get(market))) {
                continue; // 该商城对当前房间隐藏
            }
            String logo = s.getLogo() == null ? "" : s.getLogo();
            String initial = initialCache.computeIfAbsent(logo, this::initialOf);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("shopName", s.getShopName());
            item.put("shareLink", s.getShareLink());
            item.put("logo", logo);
            item.put("initial", initial);
            item.put("market", market);
            items.add(item);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        m.put("brandSummary", roomStore.showBrandSummary(room));
        m.put("malls", malls);
        m.put("shops", items);
        return m;
    }

    /** 去重键：商城 + 店名 */
    private static String shopKey(Shop s) {
        String market = s.getMarket() == null ? "" : s.getMarket().trim();
        String name = s.getShopName() == null ? "" : s.getShopName().trim();
        return market + "|" + name;
    }

    private static long idOf(Shop s) {
        return s == null || s.getId() == null ? 0L : s.getId();
    }

    /**
     * 同店名多行的取舍：佣金高优先 → 佣金相同取失效时间晚 → 还相同取 id 大。
     * 佣金为 null 视为最低；expireTime 不可解析视为最旧。
     */
    private static int comparePick(Shop a, Shop b) {
        double ca = a == null || a.getCommissionRate() == null ? Double.NEGATIVE_INFINITY : a.getCommissionRate();
        double cb = b == null || b.getCommissionRate() == null ? Double.NEGATIVE_INFINITY : b.getCommissionRate();
        if (ca != cb) {
            return ca > cb ? 1 : -1;
        }
        int cmp = compareExpire(a, b);
        if (cmp != 0) {
            return cmp;
        }
        return Long.compare(idOf(a), idOf(b));
    }

    /**
     * 比较失效时间：能解析的两条取晚者优先；一边解析不了 = 视为最旧（排最后）；都解析不了算相等。
     * 用于同店名多行时挑「链接可用最久」的一条。
     */
    private static int compareExpire(Shop a, Shop b) {
        LocalDateTime ea = parseExpire(a == null ? null : a.getExpireTime());
        LocalDateTime eb = parseExpire(b == null ? null : b.getExpireTime());
        if (ea == null && eb == null) {
            return 0;
        }
        if (ea == null) {
            return -1;
        }
        if (eb == null) {
            return 1;
        }
        return ea.compareTo(eb);
    }

    /**
     * 解析 expireTime：兼容 "yyyy-MM-dd HH:mm:ss" / "yyyy-MM-dd HH:mm" / "yyyy-MM-dd"（含 T 分隔、/ 分隔）。
     * 空值、脏数据一律返回 null，绝不抛异常（避免一条脏数据把整个客户页打挂）。
     */
    private static LocalDateTime parseExpire(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().replace('T', ' ').replace('/', '-');
        if (s.isEmpty()) {
            return null;
        }
        if (s.length() > 19) {
            s = s.substring(0, 19);   // 去掉毫秒 / 时区尾巴
        }
        for (String pattern : EXPIRE_PATTERNS) {
            try {
                return LocalDateTime.parse(s, DateTimeFormatter.ofPattern(pattern));
            } catch (Exception ignored) {
                // 格式不匹配就换下一个
            }
        }
        try {
            return LocalDate.parse(s, DATE_ONLY).atStartOfDay();
        } catch (Exception ignored) {
            return null;
        }
    }

    private String initialOf(String name) {
        String s = name == null ? "" : name.trim();
        if (s.isEmpty()) {
            return "#";
        }
        char first = s.charAt(0);
        if (first < 128 && Character.isLetter(first)) {
            return String.valueOf(Character.toUpperCase(first));
        }
        try {
            String py = PinyinHelper.getShortPinyin(s);
            if (py != null && !py.isEmpty()) {
                char c = Character.toUpperCase(py.charAt(0));
                if (Character.isLetter(c)) {
                    return String.valueOf(c);
                }
            }
        } catch (Exception e) {
            // 忽略，走兜底
        }
        return "#";
    }

    private Map<String, Object> disabled() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", false);
        m.put("shops", new ArrayList<>());
        return m;
    }
}
