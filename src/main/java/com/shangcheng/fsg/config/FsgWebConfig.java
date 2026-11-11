package com.shangcheng.fsg.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * fsg 模块 Web 配置：/shangcheng/fsg、/shangcheng/fsg/ 打开人工登录页
 */
@Configuration
public class FsgWebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/shangcheng/fsg").setViewName("forward:/shangcheng/fsg/index.html");
        registry.addViewController("/shangcheng/fsg/").setViewName("forward:/shangcheng/fsg/index.html");
    }
}
