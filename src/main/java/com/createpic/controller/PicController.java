package com.createpic.controller;

import com.createpic.model.AgentConfig;
import com.createpic.model.GenerateResult;
import com.createpic.model.PromptPair;
import com.createpic.service.AgentService;
import com.createpic.service.AnalyzeService;
import com.createpic.service.GenerateService;
import com.createpic.service.ProfileService;
import com.createpic.service.WorkflowService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 图片生成接口（统一前缀 /api/pic，方便将来并入大项目）
 */
@RestController
@RequestMapping("/api/pic")
public class PicController {

    private final GenerateService generateService;
    private final AnalyzeService analyzeService;
    private final ProfileService profileService;
    private final AgentService agentService;
    private final WorkflowService workflowService;

    public PicController(GenerateService generateService, AnalyzeService analyzeService,
                         ProfileService profileService, AgentService agentService,
                         WorkflowService workflowService) {
        this.generateService = generateService;
        this.analyzeService = analyzeService;
        this.profileService = profileService;
        this.agentService = agentService;
        this.workflowService = workflowService;
    }

    /** Agent 分析规则：获取/保存 */
    @GetMapping("/agent")
    public AgentConfig getAgent() {
        return agentService.get();
    }

    @PutMapping("/agent")
    public AgentConfig saveAgent(@RequestBody AgentConfig c) {
        return agentService.save(c);
    }

    /** Agent/工作流 Markdown：获取/保存（独立文件） */
    @GetMapping("/workflow")
    public Map<String, String> getWorkflow() {
        return Map.of("md", workflowService.get());
    }

    @PutMapping("/workflow")
    public Map<String, String> saveWorkflow(@RequestBody Map<String, String> body) {
        workflowService.save(body.getOrDefault("md", ""));
        return Map.of("ok", "true");
    }

    /**
     * 第一步：生成提示词（中文 + 英文）
     */
    @PostMapping("/prompt")
    public Mono<ResponseEntity<PromptPair>> prompt(
            @RequestParam(value = "requirement", required = false) String requirement,
            @RequestParam(value = "style", required = false) String style,
            @RequestParam(value = "image", required = false) List<MultipartFile> images) throws IOException {
        List<byte[]> refs = new ArrayList<>();
        List<String> mimes = new ArrayList<>();
        if (images != null) {
            for (MultipartFile f : images) {
                if (!f.isEmpty()) {
                    refs.add(f.getBytes());
                    mimes.add(f.getContentType() != null ? f.getContentType() : "image/jpeg");
                }
            }
        }
        return analyzeService.promptPair(profileService.getCurrent(),
                        requirement == null ? "" : requirement, style,
                        refs.isEmpty() ? null : refs,
                        refs.isEmpty() ? null : mimes)
                .map(ResponseEntity::ok);
    }

    /**
     * 把中文提示词翻译成英文（DeepSeek）
     */
    @PostMapping("/translate")
    public Mono<ResponseEntity<Map<String, Object>>> translate(@RequestBody Map<String, String> body) {
        String zh = body.getOrDefault("zh", "");
        if (zh.isBlank()) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", "中文提示词为空");
            return Mono.just(ResponseEntity.badRequest().body(err));
        }
        return analyzeService.translate(zh)
                .map(en -> {
                    Map<String, Object> ok = new HashMap<>();
                    ok.put("en", en);
                    return ResponseEntity.ok(ok);
                })
                .onErrorResume(e -> {
                    Map<String, Object> err = new HashMap<>();
                    err.put("error", e.getMessage());
                    return Mono.just(ResponseEntity.badRequest().body(err));
                });
    }

    /**
     * 第二步：用提示词生图（可传已确认的英文 prompt，不传则自动生成）
     */
    @PostMapping("/generate")
    public Mono<ResponseEntity<Map<String, Object>>> generate(
            @RequestParam(value = "requirement", required = false) String requirement,
            @RequestParam(value = "style", required = false) String style,
            @RequestParam(value = "prompt", required = false) String prompt,
            @RequestParam(value = "image", required = false) List<MultipartFile> images) throws IOException {

        List<byte[]> refs = new ArrayList<>();
        List<String> mimes = new ArrayList<>();
        if (images != null) {
            for (MultipartFile f : images) {
                if (!f.isEmpty()) {
                    refs.add(f.getBytes());
                    mimes.add(f.getContentType() != null ? f.getContentType() : "image/jpeg");
                }
            }
        }
        List<byte[]> refImages = refs.isEmpty() ? null : refs;
        List<String> refMimes = refs.isEmpty() ? null : mimes;

        Flux<GenerateResult> flux;
        if (prompt != null && !prompt.isBlank()) {
            flux = generateService.generateWithPrompt(prompt, refImages, refMimes);
        } else if (requirement != null && !requirement.isBlank()) {
            flux = generateService.generate(requirement, style, refImages, refMimes);
        } else {
            return Mono.just(ResponseEntity.badRequest().body(Map.of("error", "缺少 prompt 或 requirement")));
        }

        return flux.map(PicController::wrap).collectList().map(list -> {
            Map<String, Object> body = new HashMap<>();
            body.put("results", list);
            return ResponseEntity.ok(body);
        });
    }

    private static Map<String, Object> wrap(GenerateResult r) {
        Map<String, Object> m = new HashMap<>();
        m.put("provider", r.getProvider());
        if (r.isFailed()) {
            m.put("error", r.getError());
        } else {
            m.put("image", "data:image/png;base64,"
                    + Base64.getEncoder().encodeToString(r.getImage()));
        }
        return m;
    }
}
