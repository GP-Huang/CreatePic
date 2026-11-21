package com.shangcheng.dxt.controller;

import com.database.shangcheng.Shop;
import com.database.shangcheng.ShopRepository;
import com.github.stuxuhai.jpinyin.PinyinHelper;
import com.zzz.RoomStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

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
        // 同商城同店名只输出一条（ZDS 同名直播间多商品会有多行）：保留最后加入的那条（id 最大）
        List<Shop> all = shopRepository.findAll();
        Map<String, Long> bestIdByKey = new LinkedHashMap<>();
        for (Shop s : all) {
            String key = shopKey(s);
            Long cur = bestIdByKey.get(key);
            long id = s.getId() == null ? 0 : s.getId();
            if (cur == null || id > cur) {
                bestIdByKey.put(key, id);
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Shop s : all) {
            long id = s.getId() == null ? 0 : s.getId();
            Long keep = bestIdByKey.get(shopKey(s));
            if (keep != null && keep != id) {
                continue;   // 同店名的旧行不输出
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
