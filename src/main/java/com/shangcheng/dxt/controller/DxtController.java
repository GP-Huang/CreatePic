package com.shangcheng.dxt.controller;

import com.database.shangcheng.Brand;
import com.database.shangcheng.BrandRepository;
import com.database.shangcheng.Shop;
import com.database.shangcheng.ShopRepository;
import com.shangcheng.dxt.model.DxtCaptcha;
import com.shangcheng.dxt.service.DxtAuthService;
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
 * dxt 商城接口，统一挂在 /api/dxt 下。
 */
@RestController
@RequestMapping("/api/dxt")
public class DxtController {

    /** 当前商城标识：dxt */
    private static final String MARKET = "dxt";

    private static final Logger log = LogManager.getLogger(DxtController.class);

    private final DxtAuthService authService;
    private final ShopRepository shopRepository;
    private final BrandRepository brandRepository;

    public DxtController(DxtAuthService authService,
                         ShopRepository shopRepository,
                         BrandRepository brandRepository) {
        this.authService = authService;
        this.shopRepository = shopRepository;
        this.brandRepository = brandRepository;
    }

    /** 获取一张新验证码（uuid + base64 图片），人工识别后带着验证码调 /login */
    @GetMapping("/captcha")
    public DxtCaptcha captcha() {
        return authService.fetchCaptcha();
    }

    /** 识别验证码后登录：body = {"code": "xxxx"} */
    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body) {
        Object code = body.get("code");
        if (code == null) {
            throw new IllegalArgumentException("缺少 code 参数");
        }
        log.info("dxt 登录请求");
        return authService.login(code.toString());
    }

    /** 查看当前登录状态 */
    @GetMapping("/status")
    public Map<String, Object> status() {
        return authService.status();
    }

    /** 选品库搜索（只返回 shopName / commissionRate / shareLink，不泄露上游信息） */
    @GetMapping("/catalog/items")
    public Map<String, Object> catalogItems(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "categoryId", required = false) String categoryId,
            @RequestParam(value = "brandId", required = false) String brandId,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "current", defaultValue = "1") int current,
            @RequestParam(value = "size", defaultValue = "24") int size,
            @RequestParam(value = "favorite", required = false) String favorite) {
        log.info("dxt 选品库搜索：keyword={} size={}", keyword, size);
        return authService.searchItems(keyword, categoryId, brandId, sort, current, size, favorite);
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
        log.info("dxt 新增品牌：{}", name);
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
        log.info("dxt 删除品牌（含其店铺）：{}", logo);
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
        String expireTime = str(body == null ? null : body.get("expireTime"));
        Double commissionRate = dbl(body == null ? null : body.get("commissionRate"));

        if (shopName == null || shopName.isBlank()) {
            throw new IllegalArgumentException("缺少 shopName");
        }
        if (logo == null || logo.isBlank()) {
            throw new IllegalArgumentException("缺少品牌");
        }
        if (shopRepository.existsByMarketAndShopName(MARKET, shopName.trim())) {
            throw new IllegalArgumentException("店铺已存在：" + shopName.trim());
        }

        Shop s = new Shop();
        s.setMarket(MARKET);
        s.setLogo(logo.trim());
        s.setShopName(shopName.trim());
        s.setShareLink(shareLink);
        s.setExpireTime(expireTime);
        s.setCommissionRate(commissionRate);
        shopRepository.insert(s);
        log.info("dxt 新增店铺：{} 品牌={} 佣金={}", s.getShopName(), s.getLogo(), s.getCommissionRate());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    @DeleteMapping("/shops/{shopName}")
    public Map<String, Object> removeShop(@PathVariable String shopName) {
        shopRepository.deleteByMarketAndShopName(MARKET, shopName);
        log.info("dxt 删除店铺：{}", shopName);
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
