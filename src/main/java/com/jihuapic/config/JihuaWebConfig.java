package com.jihuapic.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Paths;

/**
 * 极画（复刻）模块的 Web 配置：
 * 1. /jihua、/jihua/ 直接打开前端页面
 * 2. /api/design/files/** 映射到本地工作目录，用于访问上传/生成的图片
 */
@Configuration
public class JihuaWebConfig implements WebMvcConfigurer {

    @Value("${jihua.work-dir:./data/jihua}")
    private String workDir;

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/jihua").setViewName("forward:/jihua/index.html");
        registry.addViewController("/jihua/").setViewName("forward:/jihua/index.html");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String abs = Paths.get(workDir).toAbsolutePath().normalize().toString().replace('\\', '/');
        if (!abs.endsWith("/")) {
            abs = abs + "/";
        }
        registry.addResourceHandler("/api/design/files/**")
                .addResourceLocations("file:" + abs);
    }
}
