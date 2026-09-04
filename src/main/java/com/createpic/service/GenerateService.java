package com.createpic.service;

import com.createpic.model.GenerateResult;
import com.createpic.model.ProductProfile;
import com.createpic.model.PromptPair;
import com.createpic.provider.ImageProvider;
import com.createpic.provider.ProviderFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * 编排：生成提示词(DeepSeek/规则) -> 并发生成 -> 汇总各提供方结果
 */
@Service
public class GenerateService {

    private final ProviderFactory factory;
    private final AnalyzeService analyzeService;
    private final ProfileService profileService;

    public GenerateService(ProviderFactory factory, AnalyzeService analyzeService,
                           ProfileService profileService) {
        this.factory = factory;
        this.analyzeService = analyzeService;
        this.profileService = profileService;
    }

    /** 自动生成提示词后生图（分析用全部图，生图参考用第一张） */
    public Flux<GenerateResult> generate(String requirement, String style,
                                         List<byte[]> images, List<String> mimes) {
        ProductProfile profile = profileService.getCurrent();
        return analyzeService.promptPair(profile, requirement, style, images, mimes)
                .map(PromptPair::getEn)
                .flux()
                .flatMap(prompt -> dispatch(prompt, first(images), firstMime(mimes)));
    }

    /** 用用户确认过的英文提示词直接生图（参考第一张图） */
    public Flux<GenerateResult> generateWithPrompt(String prompt,
                                                   List<byte[]> images, List<String> mimes) {
        return dispatch(prompt, first(images), firstMime(mimes));
    }

    private byte[] first(List<byte[]> l) {
        return (l == null || l.isEmpty()) ? null : l.get(0);
    }

    private String firstMime(List<String> l) {
        return (l == null || l.isEmpty() || l.get(0) == null) ? "image/jpeg" : l.get(0);
    }

    private Flux<GenerateResult> dispatch(String prompt, byte[] refImage, String refMime) {
        List<ImageProvider> providers = factory.activeProviders();
        if (providers.isEmpty()) {
            return Flux.error(new RuntimeException("没有启用的生图 API，请先到「API配置」添加并启用"));
        }
        // 并发生成；单个失败不影响其他（把错误塞进结果）
        return Flux.fromIterable(providers)
                .flatMap(p -> p.generate(prompt, refImage, refMime)
                                .map(bytes -> new GenerateResult(p.name(), bytes))
                                .onErrorResume(e -> Mono.just(new GenerateResult(p.name(), e.getMessage(), true))),
                        providers.size());
    }
}
