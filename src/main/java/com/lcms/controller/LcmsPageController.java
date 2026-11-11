package com.lcms.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 页面路由：/lcms 转发到静态页 /lcms/index.html。
 * 其余页面（account/order/person/status）由 Spring Boot 静态资源自动托管。
 */
@Controller
public class LcmsPageController {

    @GetMapping({"/lcms", "/lcms/"})
    public String index() {
        return "forward:/lcms/index.html";
    }
}
