package com.shangcheng.zds.controller;

import com.database.shangcheng.Brand;
import com.database.shangcheng.BrandRepository;
import com.database.shangcheng.Shop;
import com.database.shangcheng.ShopRepository;
import com.shangcheng.zds.service.ZdsAuthService;
import com.shangcheng.util.BrandSorter;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * zds 商城接口，统一挂在 /api/zds 下。
 */
@RestController
@RequestMapping("/api/zds")
public class ZdsController {

    /** 当前商城标识：zds */
    private static final String MARKET = "zds";

    private static final Logger log = LogManager.getLogger(ZdsController.class);

    private final ZdsAuthService authService;
    private final ShopRepository shopRepository;
    private final BrandRepository brandRepository;

    public ZdsController(ZdsAuthService authService,
                         ShopRepository shopRepository,
                         BrandRepository brandRepository) {
        this.authService = authService;
        this.shopRepository = shopRepository;
        this.brandRepository = brandRepository;
    }

    /** 账号密码直登（无验证码） */
    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody(required = false) Map<String, Object> body) {
        log.info("zds 登录请求");
        return authService.login();
    }

    /** 查看当前登录状态 */
    @GetMapping("/status")
    public Map<String, Object> status() {
        return authService.status();
    }

    /** 高佣产品库搜索（只返回 shopName / commissionRate / shareLink / brand / title） */
    @GetMapping("/catalog/items")
    public Map<String, Object> catalogItems(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "current", defaultValue = "1") int current,
            @RequestParam(value = "size", defaultValue = "199") int size) {        log.info("zds 选品库搜索：keyword={} size={}", keyword, size);        return authService.searchItems(keyword, current, size);
    }

    /** 商品排行榜（orderRanking），作为商城页本地库优先搜索 */
    @GetMapping("/ranking")
    public Map<String, Object> ranking(@RequestParam(value = "type", defaultValue = "2") int type) {
        log.info("zds 商品排行榜：type={}", type);
        return authService.rankingList(type);
    }

    /* ---------- 品牌 ---------- */

    @GetMapping("/brands")
    public Map<String, Object> brands() {
        List<Brand> list = brandRepository.findByMarket(MARKET);
        list.sort(BrandSorter.BY_PINYIN);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("brands", list);
        return m;
    }

    @PostMapping("/brands")
    public Map<String, Object> addBrand(@RequestBody Map<String, String> body) {
        String logo = body == null ? null : body.get("logo");
        if (logo == null || logo.isBlank()) {
            throw new IllegalArgumentException("缺少品牌名字");
        }
        String name = logo.trim();
        if (brandRepository.findByMarketAndLogo(MARKET, name) != null) {
            throw new IllegalArgumentException("品牌已存在");
        }
        Brand b = new Brand();
        b.setMarket(MARKET);
        b.setLogo(name);
        brandRepository.insert(b);
        log.info("zds 新增品牌：{}", name);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("logo", name);
        return m;
    }

    /** 删除品牌：同时删除该品牌在本商城的全部店铺 */
    @DeleteMapping("/brands/{logo}")
    public Map<String, Object> removeBrand(@PathVariable String logo) {
        if (logo == null || logo.isBlank()) {
            throw new IllegalArgumentException("缺少品牌名字");
        }
        shopRepository.deleteByMarketAndLogo(MARKET, logo);
        brandRepository.deleteByMarketAndLogo(MARKET, logo);
        log.info("zds 删除品牌（含其店铺）：{}", logo);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    /* ---------- 店铺（落库 shop 表） ---------- */

    @GetMapping("/shops")
    public Map<String, Object> shops() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("shops", shopRepository.findByMarket(MARKET));
        return m;
    }

    @PostMapping("/shops")
    public Map<String, Object> addShop(@RequestBody Map<String, Object> body) {
        String logo = str(body == null ? null : body.get("logo"));
        String shopName = str(body == null ? null : body.get("shopName"));
        String shareLink = str(body == null ? null : body.get("shareLink"));
        String productId = str(body == null ? null : body.get("productId"));
        String title = str(body == null ? null : body.get("title"));
        String expireTime = str(body == null ? null : body.get("expireTime"));
        Double commissionRate = dbl(body == null ? null : body.get("commissionRate"));
        // 数据来源：ranking=从「热门」排行榜加入（刷新时只走排行榜）；缺省视为 catalog（选品库）
        String source = str(body == null ? null : body.get("source"));
        String src = "ranking".equalsIgnoreCase(source == null ? "" : source.trim()) ? "ranking" : "catalog";

        if (shopName == null || shopName.isBlank()) {
            throw new IllegalArgumentException("缺少 shopName");
        }
        if (logo == null || logo.isBlank()) {
            throw new IllegalArgumentException("缺少品牌");
        }
        if (shopRepository.existsByMarketAndShopNameAndLink(MARKET, shopName.trim(), shareLink)) {
            throw new IllegalArgumentException("该直播间商品已存在：" + shopName.trim());
        }

        Shop s = new Shop();
        s.setMarket(MARKET);
        s.setLogo(logo.trim());
        s.setShopName(shopName.trim());
        s.setShareLink(shareLink);
        s.setProductId(productId);
        s.setTitle(title);
        s.setExpireTime(expireTime);
        s.setCommissionRate(commissionRate);
        s.setSource(src);
        shopRepository.insert(s);
        log.info("zds 新增店铺：{} 品牌={} 佣金={} 来源={}", s.getShopName(), s.getLogo(), s.getCommissionRate(), src);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    @DeleteMapping("/shops/{shopName}")
    public Map<String, Object> removeShop(@PathVariable String shopName,
                                          @RequestParam(value = "shareLink", required = false) String shareLink) {
        if (shareLink != null && !shareLink.isBlank()) {
            shopRepository.deleteByMarketAndShopNameAndLink(MARKET, shopName, shareLink);
        } else {
            shopRepository.deleteByMarketAndShopName(MARKET, shopName);
        }
        log.info("zds 删除店铺：{} link={}", shopName, shareLink);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static Double dbl(Object o) {
        if (o == null) return null;
        try {
            return Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
