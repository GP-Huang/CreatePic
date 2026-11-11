package com.shangcheng.zds.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * zds 模块 Web 配置：/shangcheng/zds、/shangcheng/zds/ 打开登录页
 */
@Configuration
public class ZdsWebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/shangcheng/zds").setViewName("forward:/shangcheng/zds/index.html");
        registry.addViewController("/shangcheng/zds/").setViewName("forward:/shangcheng/zds/index.html");
    }
}
