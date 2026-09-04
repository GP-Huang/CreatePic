package com.createpic.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 让 /pic/ 直接打开页面（转发到 /pic/index.html）
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/pic").setViewName("forward:/pic/index.html");
        registry.addViewController("/pic/").setViewName("forward:/pic/index.html");
    }
}
