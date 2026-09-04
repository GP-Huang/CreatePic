package com.createpic.service;

import com.createpic.config.AppProperties;
import com.createpic.model.ProductProfile;
import com.createpic.model.ProfileStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * 多商品基本信息管理：持久化到 {work-dir}/profiles.json
 * 规则：商品名称必填，其他可空；生图用「当前选中」的商品
 */
@Service
public class ProfileService {

    private final Path file;
    private final ObjectMapper mapper = new ObjectMapper();

    public ProfileService(AppProperties props) {
        this.file = Path.of(props.getWorkDir(), "profiles.json");
    }

    private synchronized ProfileStore load() {
        try {
            if (!Files.exists(file)) {
                return new ProfileStore();
            }
            return mapper.readValue(file.toFile(), ProfileStore.class);
        } catch (IOException e) {
            return new ProfileStore();
        }
    }

    private synchronized void save(ProfileStore s) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            mapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), s);
        } catch (IOException e) {
            throw new RuntimeException("保存商品信息失败: " + e.getMessage(), e);
        }
    }

    public ProfileStore get() {
        return load();
    }

    public ProductProfile add(ProductProfile p) {
        requireName(p);
        ProfileStore s = load();
        p.setId(UUID.randomUUID().toString());
        if (s.getCurrentId() == null || s.getCurrentId().isBlank()) {
            s.setCurrentId(p.getId());
        }
        s.getItems().add(p);
        save(s);
        return p;
    }

    public ProductProfile update(String id, ProductProfile p) {
        requireName(p);
        ProfileStore s = load();
        for (ProductProfile it : s.getItems()) {
            if (it.getId().equals(id)) {
                it.setProductName(p.getProductName());
                it.setCategory(p.getCategory());
                it.setSellingPoints(p.getSellingPoints());
                it.setTargetAudience(p.getTargetAudience());
                it.setScene(p.getScene());
                it.setStyle(p.getStyle());
                it.setRatio(p.getRatio());
                save(s);
                return it;
            }
        }
        throw new RuntimeException("商品不存在: " + id);
    }

    public void delete(String id) {
        ProfileStore s = load();
        s.getItems().removeIf(it -> it.getId().equals(id));
        if (id.equals(s.getCurrentId())) {
            s.setCurrentId(s.getItems().isEmpty() ? "" : s.getItems().get(0).getId());
        }
        save(s);
    }

    public ProductProfile select(String id) {
        ProfileStore s = load();
        boolean found = s.getItems().stream().anyMatch(it -> it.getId().equals(id));
        if (!found) {
            throw new RuntimeException("商品不存在: " + id);
        }
        s.setCurrentId(id);
        save(s);
        return currentOf(s);
    }

    /** 生图用的当前商品 */
    public ProductProfile getCurrent() {
        return currentOf(load());
    }

    private ProductProfile currentOf(ProfileStore s) {
        if (s.getItems().isEmpty()) {
            return new ProductProfile();
        }
        return s.getItems().stream()
                .filter(it -> it.getId().equals(s.getCurrentId()))
                .findFirst()
                .orElse(s.getItems().get(0));
    }

    private void requireName(ProductProfile p) {
        if (p.getProductName() == null || p.getProductName().isBlank()) {
            throw new RuntimeException("商品名称不能为空");
        }
    }
}
