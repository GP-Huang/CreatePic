package com.shangcheng.dxt.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * dxt 模块 Web 配置：/shangcheng/dxt、/shangcheng/dxt/ 打开人工登录页
 */
@Configuration
public class DxtWebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/shangcheng/dxt").setViewName("forward:/shangcheng/dxt/index.html");
        registry.addViewController("/shangcheng/dxt/").setViewName("forward:/shangcheng/dxt/index.html");
    }
}
