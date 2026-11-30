/**
 * 嵌入 provider 的**具体实现**（各家 HTTP 调用与响应解析）：OpenAI / AzureOpenAI / Gemini / Jina /
 * Nvidia / Ollama / Aliyun / Volcengine / Zhipu。公共骨架
 * {@link com.ragagent.modelruntime.embedding.provider.BaseEmbedder}（重试取首个非空批、维度覆盖、自定义头）也在这里。
 *
 * <p>框架面（{@link com.ragagent.modelruntime.api.Embedder} 接口、{@code EmbedderFactory} 选择器、
 * {@code EmbeddingHttp}/{@code ProviderJson} 传输与编码、池化）留在 {@code com.ragagent.modelruntime.embedding} 根包。</p>
 */
package com.ragagent.modelruntime.embedding.provider;
