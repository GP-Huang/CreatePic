package com.zzz;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * 短链入口：{@code /1} → {@code /dhg/zzz/fudai.html}（猛中福袋）。
 *
 * <p>为什么用 302 而不是 forward：`fudai.html` 与 `nav.js` 都靠 {@code location.pathname}
 * 推导房间号（`segs[1] === 'zzz'`），forward 会保持地址栏为 `/1`，导致 ROOM=null、
 * 接口变成外层 `/api/zzz/fudai`（恒 disabled），页面拿不到数据。
 *
 * <p>安全：目标地址是**写死的常量**，不读任何请求参数 → 无开放重定向 / 无路径穿越；
 * 也不做 `/1/**` 透传，不会被当成反向代理。房间不存在时返回 404，避免跳死链。
 */
@RestController
public class ShortLinkController {

    /** 目标房间 */
    private static final String ROOM = "dhg";
    /** 目标页面 */
    private static final String TARGET = "/dhg/zzz/fudai.html";

    private final RoomStore roomStore;

    public ShortLinkController(RoomStore roomStore) {
        this.roomStore = roomStore;
    }

    @GetMapping("/1")
    public ResponseEntity<Void> toFudai() {
        if (!roomStore.exists(ROOM)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .cacheControl(CacheControl.noStore())
                .location(URI.create(TARGET))
                .build();
    }
}
