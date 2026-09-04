package com.createpic.controller;

import com.createpic.model.ApiConfig;
import com.createpic.service.ApiConfigService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * API 配置管理接口
 */
@RestController
@RequestMapping("/api/pic/config")
public class ApiConfigController {

    private final ApiConfigService service;

    public ApiConfigController(ApiConfigService service) {
        this.service = service;
    }

    @GetMapping("/apis")
    public List<ApiConfig> list() {
        return service.list();
    }

    @PostMapping("/apis")
    public ApiConfig add(@RequestBody ApiConfig c) {
        return service.add(c);
    }

    @PutMapping("/apis/{id}")
    public ApiConfig update(@PathVariable String id, @RequestBody ApiConfig c) {
        return service.update(id, c);
    }

    @DeleteMapping("/apis/{id}")
    public void delete(@PathVariable String id) {
        service.delete(id);
    }

    @PostMapping("/apis/{id}/enable")
    public ApiConfig enable(@PathVariable String id) {
        return service.setEnabled(id, true);
    }

    @PostMapping("/apis/{id}/disable")
    public ApiConfig disable(@PathVariable String id) {
        return service.setEnabled(id, false);
    }
}
