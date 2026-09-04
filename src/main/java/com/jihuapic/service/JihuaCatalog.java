package com.jihuapic.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极画模块的静态目录：工具、套餐、优秀案例。
 * 与参考站 ijihua.cn 对齐（结构一致，内容为本地复刻版）。
 */
@Component
public class JihuaCatalog {

    public static class Tool {
        public String key;
        public String name;
        public String category;   // generate / edit
        public String desc;
        public int cost;
        public String emoji;
        public boolean needImage = true;

        public Tool(String key, String name, String category, String desc, int cost, String emoji) {
            this(key, name, category, desc, cost, emoji, true);
        }

        public Tool(String key, String name, String category, String desc, int cost, String emoji, boolean needImage) {
            this.key = key;
            this.name = name;
            this.category = category;
            this.desc = desc;
            this.cost = cost;
            this.emoji = emoji;
            this.needImage = needImage;
        }
    }

    private final List<Tool> tools = List.of(
        // ---- 极画生图 ----
        new Tool("product-kit", "商品主图", "generate", "上传商品图，一键生成白底、场景、卖点等完整套图", 10, "🖼️"),
        new Tool("product-detail", "商品详情", "generate", "上传商品图，一键生成卖点、参数、细节等全套详情长图", 10, "📄"),
        new Tool("viral-clone", "爆款复刻", "generate", "上传参考爆款图，一键复刻同款风格商品图", 10, "🔥"),
        new Tool("free-creation", "创意生图", "generate", "上传参考图、描述你的想法，自由创作电商图", 10, "🎨", false),
        // ---- AI 修图 ----
        new Tool("local-redraw", "局部重绘", "edit", "涂抹指定区域，通过文字描述重绘局部", 5, "🖌️"),
        new Tool("background-remove", "一键抠图", "edit", "智能识别主体，一键去除图片背景", 0, "✂️"),
        new Tool("watermark-remove", "去除水印", "edit", "涂抹水印区域，智能去除水印与遮挡文字", 0, "🧽"),
        new Tool("product-retouch", "产品精修", "edit", "优化商品质感与画面细节，提升展示效果", 5, "✨"),
        new Tool("image-translate", "图片翻译", "edit", "保留原有版式，将图片文字翻译为目标语言", 5, "🌐"),
        new Tool("image-expand", "智能扩图", "edit", "智能补全画面边缘，扩展图片构图", 5, "🔍"),
        new Tool("product-recolor", "商品换色", "edit", "保持商品结构不变，快速替换主体颜色", 5, "🎨"),
        new Tool("rotate-angle", "旋转角度", "edit", "调整商品展示视角，生成新的观察角度", 5, "🔄")
    );

    public List<Tool> getTools() {
        return tools;
    }

    public Tool getTool(String key) {
        return tools.stream().filter(t -> t.key.equals(key)).findFirst().orElse(null);
    }

    public Map<String, Object> getOptionsForm() {
        Map<String, Object> form = new LinkedHashMap<>();
        List<Map<String, Object>> generate = new ArrayList<>();
        List<Map<String, Object>> edit = new ArrayList<>();
        for (Tool t : tools) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", t.key);
            m.put("name", t.name);
            m.put("category", t.category);
            m.put("desc", t.desc);
            m.put("cost", t.cost);
            m.put("emoji", t.emoji);
            m.put("needImage", t.needImage);
            (t.category.equals("generate") ? generate : edit).add(m);
        }
        form.put("generate", generate);
        form.put("edit", edit);
        return form;
    }

    /** 积分套餐（对齐参考站） */
    public List<Map<String, Object>> getPackages() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(pkg("基础包", "注册即送", 9.90, 29.90, 100, 0, 10, "0.99"));
        list.add(pkg("标准包", "限时赠送", 19.90, 69.90, 200, 50, 25, "0.79"));
        list.add(pkg("专业包", "限时赠送", 29.90, 129.90, 300, 150, 45, "0.66"));
        list.add(pkg("旗舰包", "限时赠送", 69.90, 249.90, 700, 500, 120, "0.58"));
        return list;
    }

    private Map<String, Object> pkg(String name, String tag, double price, double orig,
                                    int basePoints, int bonusPoints, int images, String per) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("tag", tag);
        m.put("price", price);
        m.put("original", orig);
        m.put("basePoints", basePoints);
        m.put("bonusPoints", bonusPoints);
        m.put("images", images);
        m.put("perImage", per);
        return m;
    }

    /** 优秀案例（分类 + 标题 + 描述） */
    public List<Map<String, Object>> getCases() {
        String[][] data = {
            {"商品主图", "白底主图", "纯净白底，突出商品主体，适合平台主图"},
            {"商品主图", "场景主图", "自然场景氛围，提升点击率"},
            {"商品主图", "卖点主图", "卖点可视化，直观呈现核心优势"},
            {"商品详情图", "详情长图", "卖点+参数+细节，排版清晰的详情页"},
            {"商品详情图", "模块详情", "模块化输出，方便直接排版落地"},
            {"爆款复刻", "同款复刻", "复刻爆款视觉风格，保留氛围替换主体"},
            {"爆款复刻", "高度复刻", "高度还原爆款图的光影与构图"},
        };
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < data.length; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", "case-" + (i + 1));
            m.put("category", data[i][0]);
            m.put("title", data[i][1]);
            m.put("desc", data[i][2]);
            m.put("hue", (i * 37) % 360);
            list.add(m);
        }
        return list;
    }

    public List<String> getCaseCategories() {
        return List.of("商品主图", "商品详情图", "爆款复刻", "创意生图", "产品精修", "一键抠图", "局部重绘", "智能扩图", "商品换色", "旋转角度");
    }
}
