package com.zzz;

import com.database.address.Address;
import com.database.address.AddressRepository;
import com.database.address.AddressText;
import com.xgcp.XgcpAuthController;
import jakarta.servlet.http.HttpSession;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地址库：
 * 客户侧 —— 房间开启 showAddress 后，/{room}/api/zzz/address 随机返回一条地址；
 * 管理侧 —— 房间管理页（lcms/roomctrl.html）用口令维护地址（增/删/查）。
 */
@RestController
public class AddressController {

    private static final Logger log = LogManager.getLogger(AddressController.class);

    private final RoomStore roomStore;
    private final AddressRepository addressRepository;
    private final String adminKey;

    public AddressController(RoomStore roomStore,
                             AddressRepository addressRepository,
                             @Value("${room.admin-key:}") String adminKey) {
        this.roomStore = roomStore;
        this.addressRepository = addressRepository;
        this.adminKey = adminKey;
    }

    // ==================== 客户随机地址 ====================

    /** 最外层 /zzz/ 恒不返回地址 */
    @GetMapping("/api/zzz/address")
    public Map<String, Object> outer() {
        return disabled();
    }

    /** 房间：随机返回一条地址（未开启 showAddress 则 disabled） */
    @GetMapping("/{room}/api/zzz/address")
    public Object random(@PathVariable String room) {
        if (!roomStore.exists(room) || !roomStore.showAddress(room)) {
            return disabled();
        }
        Address a = addressRepository.findRandom();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        if (a == null) {
            m.put("address", null);
        } else {
            Map<String, Object> item = toMap(a);
            String phone = AddressText.randomPhone();
            item.put("phone", phone);
            item.put("fullAddress", AddressText.render(a.getAddress(), phone));
            m.put("address", item);
        }
        return m;
    }

    /** 使用该地址：使用次数 +1 */
    @PostMapping("/{room}/api/zzz/address/use")
    public Object use(@PathVariable String room, @RequestBody(required = false) Map<String, Object> body) {
        if (!roomStore.exists(room) || !roomStore.showAddress(room)) {
            return disabled();
        }
        Object idObj = body == null ? null : body.get("id");
        long id = idObj instanceof Number ? ((Number) idObj).longValue() : -1L;
        int n = addressRepository.incrementCount(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", n > 0);
        return m;
    }

    // ==================== 管理员维护 ====================

    @GetMapping("/api/addresses")
    public ResponseEntity<?> list(@RequestParam(value = "key", required = false) String key, HttpSession session) {
        if (!ok(key, session)) {
            return forbidden();
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Address a : addressRepository.findAll()) {
            items.add(toMap(a));
        }
        return ResponseEntity.ok(items);
    }

    @PostMapping("/api/addresses")
    public ResponseEntity<?> add(@RequestBody Map<String, String> body, HttpSession session) {
        String key = body == null ? null : body.get("key");
        if (!ok(key, session)) {
            return forbidden();
        }
        String content = body == null ? null : body.get("content");
        List<String> lines = splitValidLines(content);
        if (lines.isEmpty()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("error", "没有有效地址（每行除去空格后需 10 个字符以上）");
            return ResponseEntity.badRequest().body(m);
        }
        int added = 0;
        for (String line : lines) {
            Address a = new Address();
            a.setAddress(line);
            addressRepository.insert(a);
            added++;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("added", added);
        return ResponseEntity.ok(m);
    }

    @DeleteMapping("/api/addresses/{id}")
    public ResponseEntity<?> delete(@PathVariable long id, @RequestParam(value = "key", required = false) String key,
                                    HttpSession session) {
        if (!ok(key, session)) {
            return forbidden();
        }
        int n = addressRepository.deleteById(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deleted", n > 0);
        return ResponseEntity.ok(m);
    }

    // ==================== 内部工具 ====================

    private Map<String, Object> toMap(Address a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("address", a.getAddress());
        m.put("count", a.getCount() == null ? 0L : a.getCount());
        return m;
    }

    private Map<String, Object> disabled() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", false);
        m.put("address", null);
        return m;
    }

    /** 管理员口令，或选品后台（/xgcp.html）已通过口令的会话 */
    private boolean ok(String key, HttpSession session) {
        if (adminKey != null && !adminKey.isEmpty() && adminKey.equals(key)) {
            return true;
        }
        if (XgcpAuthController.allowed(session)) {
            return true;
        }
        // 排查用：把（错误的）输入原样记下来，方便看出是拼错 / 多了空格 / 大小写
        log.warn("地址库口令错误：输入口令=[{}]（长度={}，期望长度={}）",
                key == null ? "<null>" : key, key == null ? 0 : key.length(),
                adminKey == null ? 0 : adminKey.length());
        return false;
    }

    private ResponseEntity<Map<String, Object>> forbidden() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", "口令错误");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(m);
    }

    /** 按行拆分，只保留除去空白后仍有 10 个字符以上的有效行（存原始行，去首尾空白） */
    private static List<String> splitValidLines(String content) {
        List<String> result = new ArrayList<>();
        if (content == null) {
            return result;
        }
        for (String raw : content.split("\\R")) {
            String line = raw == null ? "" : raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            // 除去空白（含全角空格）后统计字符数
            String noSpace = line.replaceAll("[\\s\\u3000]+", "");
            if (noSpace.length() >= 10) {
                result.add(line);
            }
        }
        return result;
    }
}
