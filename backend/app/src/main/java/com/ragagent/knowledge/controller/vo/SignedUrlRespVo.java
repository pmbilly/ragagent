package com.ragagent.knowledge.controller.vo;

/** 可直接给浏览器/播放器的签名 URL（有效期固定 7200 秒）。 */
public record SignedUrlRespVo(String url, long expiresInSeconds) {
}
