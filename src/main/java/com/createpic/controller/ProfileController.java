package com.createpic.controller;

import com.createpic.model.ProductProfile;
import com.createpic.model.ProfileStore;
import com.createpic.service.ProfileService;
import org.springframework.web.bind.annotation.*;

/**
 * 多商品基本信息接口
 */
@RestController
@RequestMapping("/api/pic/profiles")
public class ProfileController {

    private final ProfileService service;

    public ProfileController(ProfileService service) {
        this.service = service;
    }

    @GetMapping
    public ProfileStore get() {
        return service.get();
    }

    @PostMapping
    public ProductProfile add(@RequestBody ProductProfile p) {
        return service.add(p);
    }

    @PutMapping("/{id}")
    public ProductProfile update(@PathVariable String id, @RequestBody ProductProfile p) {
        return service.update(id, p);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        service.delete(id);
    }

    @PostMapping("/{id}/select")
    public ProductProfile select(@PathVariable String id) {
        return service.select(id);
    }
}
