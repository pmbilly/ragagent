package com.ragagent.modelruntime.api;

/** 流式安全的模型输出解码器（句柄/引用跨分片扣留）。 */
public interface ModelContextStream {

    String feed(String chunk);

    String flush();
}
