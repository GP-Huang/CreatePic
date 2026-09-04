package com.createpic.service;

import com.createpic.config.AppProperties;
import com.createpic.config.AppProperties.ProviderConfig;
import com.createpic.model.ProductProfile;
import com.createpic.model.PromptPair;
import com.fasterxml.jackson.databind.JsonNode;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 图片分析 API
 * - 配置的是【视觉模型】(如 qwen-vl-max / gpt-4o / 豆包视觉)：会把原图以多模态格式传入 → 真正"看图"生成提示词
 * - 配置的是【文本模型】(如 deepseek-chat)：看不了图，仅按 商品信息+需求+Agent规则 生成提示词
 * 未配置时退回规则版提示词
 */
@Service
public class AnalyzeService {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AnalyzeService.class);

    private static final String BASE_ZH =
            "你是顶尖电商创意视觉总监，为商品撰写富有想象力、能让画面\"讲故事\"的AI生图提示词。\n"
          + "【创作要求】\n"
          + "1. 主体：从参考图片识别，用具体生动的词写（形状/颜色/材质/数量/特征），不虚构主体。\n"
          + "2. 创意场景：每次构思一个有画面感的场景（如晨光窗台、大理石台面、水面漂浮的泡沫浴、绿植环绕、雾面玻璃、马卡龙色空间、咖啡吧台…），让画面有故事感；若做电商主图也可用纯白/渐变背景。\n"
          + "3. 光线氛围：不局限于影棚光，可搭配晨光、逆光、暖黄氛围灯、霓虹、丁达尔光柱等制造情绪。\n"
          + "4. 材质细节：放大局部质感（水珠、磨砂、反光、纹理、气孔、颗粒、雾面），让质感真实。\n"
          + "5. 色彩方案：给出具体配色（如奶油白+柠檬黄+薄荷绿），统一画面色调。\n"
          + "6. 情绪定调：用一个情绪词贯穿（温馨/治愈/高级/复古/梦幻/清爽/食欲感…），并把情绪写进画面。\n"
          + "7. 镜头视角：可指定微距、俯拍、45°斜拍、特写、前景虚化、景深等，增强冲击力。\n"
          + "8. 风格流派：奢华/极简/清新/可爱/国风/电影感/ins风…选一个或自创。\n"
          + "9. 构图：居中/三分法/对称/对角线/留白，按场景选最合适的。\n"
          + "10. 画质：4K超清、锐利对焦、超写实。\n"
          + "【铁律】\n"
          + "- 每次必须不同：场景、光线、色彩、情绪、视角至少 2~3 项做创意变化，绝不重复。\n"
          + "- 拒绝空话：禁止无脑堆\"晶莹剔透、细腻纹理、柔和光影、高级感\"这类万能词；要具体、有画面、有细节。\n"
          + "- 避免重复：同一主体词不要在一段里反复出现。\n"
          + "- 用中文写一段流畅的话，120字左右，只输出提示词本身，不要解释、不要序号、不要引号。";

    private final AppProperties props;
    private final ApiConfigService apiConfigService;
    private final AgentService agentService;
    private final WorkflowService workflowService;
    private final PromptService promptService;
    private final WebClient.Builder wb;

    public AnalyzeService(AppProperties props, ApiConfigService apiConfigService,
                          AgentService agentService, WorkflowService workflowService,
                          PromptService promptService, WebClient.Builder wb) {
        this.props = props;
        this.apiConfigService = apiConfigService;
        this.agentService = agentService;
        this.workflowService = workflowService;
        this.promptService = promptService;
        this.wb = wb;
    }

    /**
     * 生成提示词对（中文/英文），支持多张参考图（视觉模型可看图）
     */
    public Mono<PromptPair> promptPair(ProductProfile profile, String requirement, String style,
                                       List<byte[]> images, List<String> mimes) {
        String key = apiConfigService.getEnabledKey("analyze", "analyze");
        ProviderConfig cfg = props.getProviders().get("analyze");
        log.info("[promptPair] key={} cfg={} baseUrl={} images={}",
                key == null ? "null" : "present(" + key.length() + ")",
                cfg == null ? "null" : "present",
                cfg == null ? "null" : cfg.getBaseUrl(),
                images == null ? 0 : images.size());
        if (key == null || key.isBlank() || cfg == null || cfg.getBaseUrl().isBlank()) {
            return Mono.just(new PromptPair(
                    promptService.buildZhPrompt(profile, requirement, style),
                    promptService.buildPrompt(profile, requirement, style)));
        }

        String agentRule = agentService.get().getRule();
        boolean hasImage = images != null && !images.isEmpty();
        String userText = buildUserText(profile, requirement, style, hasImage);
        // 把 workflow.md（用户可编辑的创作手册）一起喂给模型，改 md 即可影响生成
        String workflowMd = workflowService.get();
        String systemZh = buildSystem(agentRule, BASE_ZH, workflowMd, hasImage);

        // 只生成一次中文（带图），英文用「翻译」得到（不带图，省图片 token）
        return callDeepSeek(key, cfg, systemZh, userText, images, mimes)
                .doOnNext(zh -> log.info("[promptPair] DeepSeek返回中文长度={} 内容={}",
                        zh == null ? 0 : zh.length(),
                        zh == null ? "null" : zh.substring(0, Math.min(60, zh.length()))))
                .flatMap(zh -> {
                    if (zh == null || zh.isBlank()) {
                        log.warn("[promptPair] 中文为空，走规则版兜底");
                        return Mono.just(new PromptPair(
                                promptService.buildZhPrompt(profile, requirement, style),
                                promptService.buildPrompt(profile, requirement, style)));
                    }
                    return translate(zh)
                            .map(en -> new PromptPair(zh, en))
                            .onErrorResume(e -> Mono.just(new PromptPair(zh,
                                    promptService.buildPrompt(profile, requirement, style))));
                });
    }

    private String buildSystem(String agentRule, String base, String workflowMd, boolean hasImage) {
        StringBuilder sb = new StringBuilder();
        if (agentRule != null && !agentRule.isBlank()) {
            sb.append("用户规定的图片分析规则：\n").append(agentRule).append("\n\n");
        }
        if (hasImage) {
            sb.append("用户会提供一张参考图片。请先仔细分析图片中的商品外观、颜色、构图、光影和背景，")
              .append("然后围绕图片内容创作生图提示词，商品信息只是限定生成范围。\n\n");
        }
        sb.append(base).append("\n\n");
        if (workflowMd != null && !workflowMd.isBlank()) {
            sb.append("【创作手册】以下是你可参考的创意素材库（可自由组合，不必全部使用）：\n")
              .append(workflowMd).append("\n");
        }
        return sb.toString();
    }

    /**
     * 调用分析 API：有图则用多模态格式（视觉模型可看图，支持多张），无图则纯文本
     */
    private Mono<String> callDeepSeek(String key, ProviderConfig cfg, String system,
                                      String userText, List<byte[]> images, List<String> mimes) {
        WebClient client = wb.baseUrl(cfg.getBaseUrl()).build();

        Object userContent;
        if (images != null && !images.isEmpty()) {
            List<Object> parts = new ArrayList<>();
            Map<String, Object> text = new HashMap<>();
            text.put("type", "text");
            text.put("text", userText);
            parts.add(text);

            for (int i = 0; i < images.size(); i++) {
                // 压缩图片减小请求体，避免连接被关闭/超限
                byte[] compressed = compress(images.get(i));
                Map<String, Object> img = new HashMap<>();
                img.put("type", "image_url");
                img.put("image_url", Map.of("url", "data:image/jpeg;base64,"
                        + Base64.getEncoder().encodeToString(compressed)));
                parts.add(img);
            }

            userContent = parts;
        } else {
            userContent = userText;
        }

        Map<String, Object> body = new HashMap<>();
        body.put("model", cfg.getModel());
        // 推理模型（如 deepseek-v4-flash-vision-exp）可能把内容塞进 reasoning_content 导致 content 为空，
        // 强制禁用思考，保证 content 直接输出干净结果
        if (cfg.isDisableThinking()) {
            body.put("thinking", Map.of("type", "disabled"));
        }
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", userContent)));
        body.put("temperature", 0.7);
        body.put("max_tokens", 500);

        return client.post()
                .uri("/v1/chat/completions")
                .header("Authorization", "Bearer " + key)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(Duration.ofSeconds(60))
                .retryWhen(Retry.backoff(2, Duration.ofSeconds(1))
                        .maxBackoff(Duration.ofSeconds(3))
                        .filter(e -> !(e instanceof RuntimeException)))
                .map(resp -> {
                    JsonNode msg = resp.path("choices").get(0).path("message");
                    String content = msg.path("content").asText().trim();
                    // 推理模型可能把内容放在 reasoning_content 里（content 为空）
                    if (content.isBlank()) {
                        content = msg.path("reasoning_content").asText().trim();
                    }
                    return content;
                })
                .onErrorResume(e -> {
                    log.error("图片分析调用失败: {}", e.getMessage());
                    return Mono.just("【分析失败】" + e.getMessage());
                });
    }

    /** 压缩图片到最长边1600px、JPEG质量0.85，减小请求体（<1MB 不压） */
    private static byte[] compress(byte[] src) {
        try {
            if (src == null || src.length < 1024 * 1024) {
                return src;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            Thumbnails.of(new ByteArrayInputStream(src))
                    .size(1600, 1600)
                    .outputFormat("jpg")
                    .outputQuality(0.85)
                    .toOutputStream(bos);
            return bos.toByteArray();
        } catch (Exception e) {
            return src;
        }
    }

    /**
     * 把中文提示词翻译成英文（用 DeepSeek）
     */
    public Mono<String> translate(String zh) {
        String key = apiConfigService.getEnabledKey("analyze", "analyze");
        ProviderConfig cfg = props.getProviders().get("analyze");
        if (key == null || key.isBlank() || cfg == null || cfg.getBaseUrl().isBlank()) {
            return Mono.error(new RuntimeException("未配置图片分析 API（DeepSeek），无法翻译"));
        }

        String system = "你是电商生图提示词的翻译助手。请把用户提供的中文生图提示词翻译成英文，"
                + "保持电商/摄影专业用词，只输出翻译结果，不要解释，不要加引号。";

        // 翻译用非推理模型（如 deepseek-chat），避免推理模型把译文塞进 reasoning_content
        String model = (cfg.getTranslateModel() != null && !cfg.getTranslateModel().isBlank())
                ? cfg.getTranslateModel() : cfg.getModel();

        WebClient client = wb.baseUrl(cfg.getBaseUrl()).build();

        Map<String, Object> body = new HashMap<>();
        body.put("model", model);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", zh)));
        body.put("temperature", 0.3);
        body.put("max_tokens", 800);

        return client.post()
                .uri("/v1/chat/completions")
                .header("Authorization", "Bearer " + key)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(resp -> {
                    JsonNode msg = resp.path("choices").get(0).path("message");
                    String content = msg.path("content").asText().trim();
                    // 推理模型可能把译文放在 reasoning_content 里（content 为空）
                    if (content.isBlank()) {
                        content = msg.path("reasoning_content").asText().trim();
                    }
                    return content;
                });
    }

    private String buildUserText(ProductProfile p, String requirement, String style, boolean hasImage) {
        StringBuilder sb = new StringBuilder();
        if (hasImage) {
            sb.append("用户提供了参考图片，请先识别图片中的商品主体，再围绕它创作提示词（主体以图片为准，不虚构）。\n");
        } else {
            // 没图时模型无法看图，必须给出主体信息，否则会拒答
            sb.append("没有参考图片，请以商品信息中的主体创作提示词。\n");
            if (p != null && !isBlank(p.getProductName())) {
                sb.append("商品主体: ").append(p.getProductName()).append("\n");
            }
            if (p != null && !"无".equals(nvl(p.getSellingPoints()))) {
                sb.append("核心卖点: ").append(p.getSellingPoints()).append("\n");
            }
        }
        if (p != null && !"无".equals(nvl(p.getCategory()))) {
            sb.append("商品大类(仅作范围参考，不作主体): ").append(p.getCategory()).append("\n");
        }
        if (p != null && !"无".equals(nvl(p.getTargetAudience()))) {
            sb.append("目标人群: ").append(p.getTargetAudience()).append("\n");
        }
        if (requirement != null && !requirement.isBlank()) {
            sb.append("用户本次需求: ").append(requirement).append("\n");
        }
        if (style != null && !style.isBlank()) {
            sb.append("指定风格: ").append(style).append("\n");
        }
        sb.append("请用上面的漂亮形容词描写主体，直接给出提示词。");
        return sb.toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String nvl(String s) {
        return s == null || s.isBlank() ? "无" : s;
    }
}
