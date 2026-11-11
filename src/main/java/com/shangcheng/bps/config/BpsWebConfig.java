package com.shangcheng.bps.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * bps 模块 Web 配置：/shangcheng/bps、/shangcheng/bps/ 打开商家管理页
 */
@Configuration
public class BpsWebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/shangcheng/bps").setViewName("forward:/shangcheng/bps/index.html");
        registry.addViewController("/shangcheng/bps/").setViewName("forward:/shangcheng/bps/index.html");
    }
}
