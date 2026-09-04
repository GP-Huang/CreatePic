package com.jihuapic.controller;

import com.jihuapic.model.JihuaTask;
import com.jihuapic.service.JihuaCatalog;
import com.jihuapic.service.JihuaGenerateService;
import com.jihuapic.service.PointsService;
import com.jihuapic.store.JihuaStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 极画（复刻）模块接口，统一挂在 /api/design 下，与参考站对齐。
 */
@RestController
@RequestMapping("/api/design")
public class JihuaApiController {

    private final JihuaStore store;
    private final JihuaCatalog catalog;
    private final JihuaGenerateService generateService;
    private final PointsService pointsService;

    public JihuaApiController(JihuaStore store, JihuaCatalog catalog,
                              JihuaGenerateService generateService, PointsService pointsService) {
        this.store = store;
        this.catalog = catalog;
        this.generateService = generateService;
        this.pointsService = pointsService;
    }

    /* ---------- 工作台 ---------- */

    @GetMapping("/workbench/dashboard")
    public Map<String, Object> dashboard() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("points", store.getAccount().getPoints());
        m.put("totalGenerated", store.getAccount().getTotalGenerated());
        m.put("taskCount", store.getTasks().size());
        m.put("streak", store.getAccount().getStreak());
        m.put("tools", catalog.getTools());
        return m;
    }

    @GetMapping("/workbench/recent-jobs")
    public List<JihuaTask> recentJobs() {
        List<JihuaTask> all = store.getTasks();
        return all.size() > 8 ? all.subList(0, 8) : all;
    }

    /* ---------- 工具与选项 ---------- */

    @GetMapping("/tools")
    public List<JihuaCatalog.Tool> tools() {
        return catalog.getTools();
    }

    @GetMapping("/options/form")
    public Map<String, Object> optionsForm() {
        return catalog.getOptionsForm();
    }

    /* ---------- 积分 / 签到 / 套餐 ---------- */

    @GetMapping("/points/account")
    public Object account() {
        return pointsService.account();
    }

    @GetMapping("/checkin/status")
    public Map<String, Object> checkinStatus() {
        return pointsService.status();
    }

    @PostMapping("/checkin/claim")
    public Map<String, Object> checkinClaim() {
        return pointsService.claim();
    }

    @GetMapping("/packages")
    public List<Map<String, Object>> packages() {
        return catalog.getPackages();
    }

    @PostMapping("/points/purchase")
    public Object purchase(@RequestBody Map<String, Object> body) {
        Object p = body.get("points");
        if (p == null) {
            throw new IllegalArgumentException("缺少 points 参数");
        }
        return pointsService.purchase(Integer.parseInt(p.toString()));
    }

    /* ---------- 优秀案例 ---------- */

    @GetMapping("/cases/categories")
    public List<String> caseCategories() {
        return catalog.getCaseCategories();
    }

    @GetMapping("/cases")
    public List<Map<String, Object>> cases(@RequestParam(value = "category", required = false) String category) {
        List<Map<String, Object>> all = catalog.getCases();
        if (category == null || category.isBlank()) {
            return all;
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> c : all) {
            if (category.equals(c.get("category"))) {
                result.add(c);
            }
        }
        return result;
    }

    /* ---------- 任务记录 ---------- */

    @GetMapping("/records")
    public List<JihuaTask> records(@RequestParam(value = "tool", required = false) String tool) {
        List<JihuaTask> all = store.getTasks();
        if (tool == null || tool.isBlank()) {
            return all;
        }
        List<JihuaTask> result = new ArrayList<>();
        for (JihuaTask t : all) {
            if (tool.equals(t.getTool())) {
                result.add(t);
            }
        }
        return result;
    }

    @GetMapping("/tasks/{id}")
    public JihuaTask task(@PathVariable String id) {
        JihuaTask t = store.getTask(id);
        if (t == null) {
            throw new IllegalArgumentException("任务不存在: " + id);
        }
        return t;
    }

    /* ---------- 上传与生图 ---------- */

    @PostMapping("/uploads/images")
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择图片");
        }
        String ext = ext(file.getOriginalFilename());
        String filename = "up-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + ext;
        Path target = store.getImagesDir().resolve(filename);
        Files.write(target, file.getBytes());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("url", "/api/design/files/images/" + filename);
        return m;
    }

    @PostMapping("/tasks")
    public JihuaTask createTask(@RequestParam Map<String, String> params,
                                @RequestPart(value = "images", required = false) List<MultipartFile> images) throws Exception {
        String tool = params.get("tool");
        if (tool == null || tool.isBlank()) {
            throw new IllegalArgumentException("缺少 tool 参数");
        }
        List<byte[]> bytes = new ArrayList<>();
        if (images != null) {
            for (MultipartFile f : images) {
                if (f != null && !f.isEmpty()) {
                    bytes.add(f.getBytes());
                }
            }
        }
        return generateService.generate(tool, bytes, params);
    }

    private static String ext(String name) {
        if (name == null) return ".png";
        int i = name.lastIndexOf('.');
        if (i < 0) return ".png";
        String e = name.substring(i).toLowerCase();
        return (e.equals(".jpg") || e.equals(".jpeg") || e.equals(".png") || e.equals(".webp") || e.equals(".gif")) ? e : ".png";
    }
}
