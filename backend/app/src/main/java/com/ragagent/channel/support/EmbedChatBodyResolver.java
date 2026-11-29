package com.ragagent.channel.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentengine.api.CreateKnowledgeQARequest;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.jsonbind.JsonMappers;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link EmbedChatBody} 的绑定器：保留 embed 旧语义——JSON 标量/数组是业务 400
 * {@code invalid json}；坏 JSON 仍走框架 "Malformed request body"。
 */
public final class EmbedChatBodyResolver implements HandlerMethodArgumentResolver {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(EmbedChatBody.class);
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory)
            throws Exception {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        if (request == null) {
            return null;
        }
        byte[] body = request.getInputStream().readAllBytes();
        if (body.length == 0) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(body);
            if (!node.isObject()) {
                throw BizException.of(ChannelCode.INVALID_JSON, 400);
            }
            return MAPPER.treeToValue(node, CreateKnowledgeQARequest.class);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new HttpMessageNotReadableException(
                    "Malformed request body", e, new ServletServerHttpRequest(request));
        }
    }
}
