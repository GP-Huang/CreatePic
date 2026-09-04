package com.createpic.provider;

import reactor.core.publisher.Mono;

/**
 * 图片生成提供方统一接口
 */
public interface ImageProvider {

    /** 提供方名称（对应 application.yml 里的 key，如 jimeng / doubao / tongyi / qianfan） */
    String name();

    /**
     * 生成图片
     *
     * @param prompt   提示词
     * @param refImage 参考原图（可为 null，表示文生图）
     * @param refMime  参考原图的 MIME 类型
     * @return 生成的图片字节
     */
    Mono<byte[]> generate(String prompt, byte[] refImage, String refMime);
}
