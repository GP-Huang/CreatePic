package com.shangcheng.util;

import com.database.shangcheng.Brand;
import com.github.stuxuhai.jpinyin.PinyinHelper;

import java.util.Comparator;
import java.util.Locale;

/**
 * 品牌下拉排序：按拼音首字母 A-Z，再按名称（忽略大小写）。
 * 示例：bop、博士、BUV、ddg、珍视明
 */
public final class BrandSorter {

    private BrandSorter() {
    }

    public static final Comparator<Brand> BY_PINYIN =
            Comparator.comparing((Brand b) -> key(b == null ? null : b.getLogo()));

    private static String key(String name) {
        String s = name == null ? "" : name.trim();
        if (s.isEmpty()) {
            return "";
        }
        String py;
        try {
            py = PinyinHelper.getShortPinyin(s);
        } catch (Exception e) {
            py = null;
        }
        if (py == null || py.isEmpty()) {
            py = s;
        }
        return py.toLowerCase(Locale.ROOT) + "\u0000" + s.toLowerCase(Locale.ROOT);
    }
}
