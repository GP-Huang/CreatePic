package com.jihuapic.service;

import com.jihuapic.model.JihuaTask;
import com.jihuapic.model.PointsAccount;
import com.jihuapic.store.JihuaStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 极画模块：生成/修图核心服务。
 * 优先调用真实生图接口（配置了 jihua.provider.* 时），否则用本地占位图兜底，保证流程可跑通。
 */
@Service
public class JihuaGenerateService {

    private final JihuaStore store;
    private final JihuaCatalog catalog;
    private final WebClient webClient;

    @Value("${jihua.provider.url:}")
    private String providerUrl;

    @Value("${jihua.provider.key:}")
    private String providerKey;

    @Value("${jihua.provider.model:}")
    private String providerModel;

    public JihuaGenerateService(JihuaStore store, JihuaCatalog catalog, WebClient.Builder builder) {
        this.store = store;
        this.catalog = catalog;
        this.webClient = builder.build();
    }

    public JihuaTask generate(String toolKey, List<byte[]> inputBytes, Map<String, String> params) throws Exception {
        JihuaCatalog.Tool tool = catalog.getTool(toolKey);
        if (tool == null) {
            throw new IllegalArgumentException("未知工具: " + toolKey);
        }

        String taskId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        List<String> inputUrls = saveInputs(taskId, inputBytes);

        JihuaTask task = new JihuaTask();
        task.setId(taskId);
        task.setTool(tool.key);
        task.setToolName(tool.name);
        task.setInputImages(inputUrls);
        task.setCost(tool.cost);
        task.setCreatedAt(System.currentTimeMillis());
        task.setPrompt(buildPrompt(tool, params));

        // 扣积分
        PointsAccount account = store.getAccount();
        if (tool.cost > 0 && account.getPoints() < tool.cost) {
            throw new IllegalStateException("积分不足，当前 " + account.getPoints() + " 积分，需要 " + tool.cost + " 积分。可先签到或购买套餐。");
        }

        int count = imageCount(tool);
        List<String> out = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                String url = generateOne(tool, task.getPrompt(), inputBytes, taskId, i, str(params, "ratio"));
                out.add(url);
            }
            if (tool.cost > 0) {
                account.setPoints(account.getPoints() - tool.cost);
            }
            account.setTotalGenerated(account.getTotalGenerated() + count);
            store.saveAccount();

            task.setStatus("success");
            task.setImages(out);
        } catch (Exception e) {
            task.setStatus("failed");
            task.setError(e.getMessage());
        }
        store.addTask(task);
        return task;
    }

    private String generateOne(JihuaCatalog.Tool tool, String prompt, List<byte[]> inputBytes, String taskId, int index, String ratio) {
        if (!providerUrl.isBlank() && !providerKey.isBlank()) {
            String remote = callRemoteProvider(prompt, ratio);
            if (remote != null) {
                return remote;
            }
        }
        return mockImage(tool, prompt, inputBytes, taskId, index);
    }

    /**
     * 调用 OpenAI 兼容生图接口（中转站 gpt-image-2 等）。
     * 支持返回 url 或 b64_json（b64 会落盘到本地 images 目录）。
     * 失败返回 null，由调用方走本地占位图兜底。
     */
    private String callRemoteProvider(String prompt, String ratio) {
        try {
            String model = providerModel.isBlank() ? "gpt-image-2" : providerModel;
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("prompt", prompt);
            body.put("n", 1);
            body.put("size", mapSize(ratio));
            Map<?, ?> resp = webClient.post()
                .uri(providerUrl)
                .header("Authorization", "Bearer " + providerKey)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(Map.class)
                .timeout(Duration.ofSeconds(180))
                .onErrorResume(e -> Mono.empty())
                .block();
            if (resp == null) {
                return null;
            }
            List<?> data = (List<?>) resp.get("data");
            if (data == null || data.isEmpty()) {
                return null;
            }
            Map<?, ?> first = (Map<?, ?>) data.get(0);
            Object url = first.get("url");
            if (url != null && !url.toString().isBlank()) {
                return url.toString();
            }
            Object b64 = first.get("b64_json");
            if (b64 != null && !b64.toString().isBlank()) {
                byte[] bytes = Base64.getDecoder().decode(b64.toString());
                String filename = "gen-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + ".png";
                Path file = store.getImagesDir().resolve(filename);
                Files.write(file, bytes);
                return "/api/design/files/images/" + filename;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 比例 → OpenAI 尺寸（gpt-image 系列仅支持三种固定尺寸，按宽高比就近映射） */
    private String mapSize(String ratio) {
        if (ratio == null || ratio.isBlank()) {
            return "1024x1024";
        }
        String r = ratio.trim();
        if (r.equals("4:3") || r.equals("3:2") || r.equals("16:9") || r.equals("21:9")) {
            return "1536x1024";
        }
        if (r.equals("3:4") || r.equals("2:3") || r.equals("9:16")) {
            return "1024x1536";
        }
        return "1024x1024";
    }

    /** 本地占位图：生成带渐变背景 + 工具名 + 提示词的 SVG，输入图会内嵌展示。 */
    private String mockImage(JihuaCatalog.Tool tool, String prompt, List<byte[]> inputBytes, String taskId, int index) {
        try {
            int hue = (taskId.hashCode() + index * 61) % 360;
            StringBuilder sb = new StringBuilder();
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1024\" height=\"1024\" viewBox=\"0 0 1024 1024\">");
            sb.append("<defs><linearGradient id=\"g\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">");
            sb.append("<stop offset=\"0\" stop-color=\"hsl(").append(hue).append(",80%,88%)\"/>");
            sb.append("<stop offset=\"1\" stop-color=\"hsl(").append((hue + 60) % 360).append(",75%,78%)\"/>");
            sb.append("</linearGradient></defs>");
            sb.append("<rect width=\"1024\" height=\"1024\" fill=\"url(#g)\"/>");

            if (inputBytes != null && !inputBytes.isEmpty()) {
                String b64 = Base64.getEncoder().encodeToString(inputBytes.get(0));
                sb.append("<image x=\"312\" y=\"240\" width=\"400\" height=\"400\" preserveAspectRatio=\"xMidYMid meet\" href=\"data:image/png;base64,").append(b64).append("\"/>");
            }

            sb.append("<rect x=\"140\" y=\"740\" width=\"744\" height=\"170\" rx=\"28\" fill=\"rgba(255,255,255,.9)\"/>");
            sb.append("<text x=\"512\" y=\"800\" font-size=\"44\" font-weight=\"bold\" text-anchor=\"middle\" fill=\"#30334d\" font-family=\"Microsoft YaHei, sans-serif\">").append(tool.emoji).append(" ").append(esc(tool.name)).append("</text>");
            String brief = prompt == null ? "" : prompt;
            if (brief.length() > 44) {
                brief = brief.substring(0, 44) + "…";
            }
            sb.append("<text x=\"512\" y=\"862\" font-size=\"26\" text-anchor=\"middle\" fill=\"#6b7186\" font-family=\"Microsoft YaHei, sans-serif\">").append(esc(brief)).append("</text>");
            sb.append("</svg>");

            String filename = "gen-" + taskId + "-" + index + ".svg";
            Path file = store.getImagesDir().resolve(filename);
            Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));
            return "/api/design/files/images/" + filename;
        } catch (Exception e) {
            throw new RuntimeException("生成占位图失败: " + e.getMessage(), e);
        }
    }

    private List<String> saveInputs(String taskId, List<byte[]> inputBytes) throws Exception {
        List<String> urls = new ArrayList<>();
        if (inputBytes == null) {
            return urls;
        }
        int i = 0;
        for (byte[] b : inputBytes) {
            String filename = "in-" + taskId + "-" + (i++) + ".png";
            Path file = store.getImagesDir().resolve(filename);
            Files.write(file, b);
            urls.add("/api/design/files/images/" + filename);
        }
        return urls;
    }

    private int imageCount(JihuaCatalog.Tool tool) {
        switch (tool.key) {
            case "product-kit": return 3;   // 白底图 / 场景图 / 卖点图
            case "product-detail": return 1; // 详情长图
            case "viral-clone": return 2;    // 复刻两张
            default: return 1;
        }
    }

    private String buildPrompt(JihuaCatalog.Tool tool, Map<String, String> p) {
        String ratio = str(p, "ratio");
        String ratioHint = ratio.isBlank() ? "" : "，图片比例为 " + ratio;
        String name = str(p, "name");
        String brand = str(p, "brand");
        String desc = str(p, "desc");
        String platform = str(p, "platform");
        String lang = str(p, "lang");

        switch (tool.key) {
            case "product-kit": {
                StringBuilder sb = new StringBuilder();
                sb.append("请为商品「").append(name.isBlank() ? "该商品" : name).append("」");
                if (!brand.isBlank()) sb.append("（品牌：").append(brand).append("）");
                sb.append("生成电商主图套图，包含：1) 纯净白底图，突出商品主体；2) 自然场景图，营造使用氛围；3) 卖点图，直观呈现核心卖点。");
                if (!desc.isBlank()) sb.append("商品描述：").append(desc).append("。");
                if (!platform.isBlank()) sb.append("面向").append(platform).append("平台。");
                if (!lang.isBlank()) sb.append("文案语言：").append(lang).append("。");
                sb.append("高级电商质感，商业摄影级光影，干净高级");
                sb.append(ratioHint);
                return sb.append("。").toString();
            }
            case "product-detail": {
                StringBuilder sb = new StringBuilder();
                sb.append("请为商品「").append(name.isBlank() ? "该商品" : name).append("」");
                if (!brand.isBlank()) sb.append("（品牌：").append(brand).append("）");
                sb.append("生成电商详情长图，包含卖点、参数、细节展示，排版清晰，适合电商详情页。");
                String modules = str(p, "modules");
                if (!modules.isBlank()) sb.append("包含模块：").append(modules).append("。");
                if (!desc.isBlank()) sb.append("商品描述：").append(desc).append("。");
                if (!platform.isBlank()) sb.append("面向").append(platform).append("平台。");
                sb.append(ratioHint);
                return sb.append("。").toString();
            }
            case "viral-clone": {
                String note = str(p, "note");
                return "复刻参考爆款图的视觉风格与光影，保留原图氛围与构图，替换为当前商品主体，生成同款风格商品图。"
                    + (note.isBlank() ? "" : "复刻要求：" + note + "。")
                    + (name.isBlank() ? "" : "商品名称：" + name + "。")
                    + ratioHint + "。";
            }
            case "free-creation": {
                String prompt = str(p, "prompt");
                return "创意生图：" + (prompt.isBlank() ? "自由创作一张高级电商质感的商品图" : prompt) + ratioHint + "。";
            }
            case "local-redraw": {
                String prompt = str(p, "prompt");
                return "对图片中被涂抹/框选的区域进行局部重绘，其余部分保持不变。" + (prompt.isBlank() ? "" : "重绘内容：" + prompt) + ratioHint + "。";
            }
            case "background-remove":
                return "智能识别图片中的商品主体，将背景替换为纯白背景，只保留主体，用于电商白底图。";
            case "watermark-remove":
                return "智能去除图片中涂抹/框选区域内的水印与遮挡文字，并自然填充周围画面，其余部分保持不变。";
            case "product-retouch": {
                String mode = str(p, "mode");
                String prompt = str(p, "prompt");
                String modeText = mode.isBlank() ? "综合精修" : mode;
                return "对商品图进行产品精修（" + modeText + "）：优化商品质感与画面细节，提升清晰度与高级感。"
                    + (prompt.isBlank() ? "" : "精修要求：" + prompt + "。") + ratioHint + "。";
            }
            case "image-translate": {
                String lang2 = str(p, "lang");
                return "保留图片原有版式与排版，将图片中的文字翻译为" + (lang2.isBlank() ? "英文" : lang2) + "，不改变画面其它内容。";
            }
            case "image-expand": {
                String ratio2 = str(p, "ratio");
                String scale = str(p, "scale");
                return "对图片进行智能扩图：补全画面边缘并扩展构图，保持主体不变，自然延伸背景。"
                    + (scale.isBlank() ? "" : "扩展幅度约 " + scale + "。")
                    + (ratio2.isBlank() ? "" : "目标比例 " + ratio2 + "。");
            }
            case "product-recolor": {
                String color = str(p, "color");
                return "保持商品结构与材质不变，将商品主体颜色替换为" + (color.isBlank() ? "指定颜色" : color) + "，生成新的配色商品图。";
            }
            case "rotate-angle": {
                String angle = str(p, "angle");
                return "调整商品展示视角，生成新的观察角度" + (angle.isBlank() ? "" : "（" + angle + "）") + "，保持商品主体结构不变。";
            }
            default: {
                String prompt = str(p, "prompt");
                return prompt.isBlank() ? tool.desc : prompt;
            }
        }
    }

    private static String str(Map<String, String> p, String k) {
        if (p == null) return "";
        String v = p.get(k);
        return v == null ? "" : v.trim();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
