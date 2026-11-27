package com.ragagent.channel.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.channel.api.ChannelCode;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.service.EmbedChannelService;
import com.ragagent.channel.support.CustomerIdentityToken;
import com.ragagent.channel.support.EmbedAccessPolicy;
import com.ragagent.channel.support.EmbedError;
import com.ragagent.customer.api.CustomerAccountPort;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * embed 渠道三面控制器共享的无状态 HTTP 件：请求体绑定、错误形态、
 * 上下文与组构件。原 {@code EmbedChannelController} 静态段的收口落点；
 * 只放纯函数与常量，不放业务状态。
 */
final class EmbedChannelSupport {

    static final ObjectMapper MAPPER = JsonMappers.lenient();

    private EmbedChannelSupport() {
    }

    // ── 请求体 ──

    /** 渠道 create/update 的宽松绑定体（未知字段忽略；键字母序无涉，只取值）。 */
    record EmbedChannelRequest( String name, Boolean enabled, JsonNode allowedOrigins, String welcomeMessage, Integer rateLimitPerMinute, Integer rateLimitPerDay, String primaryColor, String pageTitle, String headerTitleMode, String authMode, Boolean showSuggestedQuestions, Boolean showThinking, String widgetPosition, Boolean allowWebSearch, Boolean allowFileUpload, String defaultLocale, String webhookUrl, String webhookSecret, String agentId, String launcherIcon) {
    }

    /**
     * 请求体绑定：空 body → 400 "No content to map due to end-of-input"，坏 JSON → 解析器原文措辞（标准 Jackson 消息）。
     */
    static EmbedChannelRequest bind(String rawBody) {
        if (rawBody == null || rawBody.isEmpty()) {
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
        try {
            return MAPPER.readValue(rawBody, EmbedChannelRequest.class);
        } catch (Exception e) {
            throw BizException.of(FrameworkCode.REQUEST_BODY_MALFORMED, 400);
        }
    }

    /**
     * allowed_origins 的列值。create 路径：缺键（null 节点）落库为字符串 "null"
     * （但 handler 校验会先拒掉缺键/空数组，实际到不了 service）；存在则原样文本。
     */
    static String allowedOriginsColumn(JsonNode node) {
        return node == null ? "null" : node.toString();
    }

    /** JsonNode → List&lt;String&gt;（校验入口）。非数组 → 空列表，非字符串元素按空串。 */
    static List<String> stringList(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node == null) {
            return out;
        }
        if (node.isArray()) {
            for (JsonNode n : node) {
                out.add(n.asText(""));
            }
        }
        return out;
    }

    static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    /** 渠道 create 用的空实体（字段装配集中在管理控制器）。 */
    static EmbedChannelEntity newChannelInput() {
        return new EmbedChannelEntity();
    }

    /** 当前渠道是否配置了 SSO 签名密钥（required 未配钥时断言验签 fail-closed）。 */
    static boolean hasSecret(EmbedChannelService service, EmbedChannelEntity ch) {
        return !service.ssoSecretView(ch).current().isEmpty();
    }

    /** 身份断言三态：body 无 customerToken = absent；有则验签得 valid/invalid(带原因)。 */
    static EmbedAccessPolicy.Assertion readAssertion(EmbedChannelService service,
                                                     EmbedChannelEntity ch, String rawBody) {
        String customerToken = readCustomerToken(rawBody);
        if (customerToken.isEmpty()) {
            return EmbedAccessPolicy.Assertion.absent();
        }
        var verification = CustomerIdentityToken.verify(service.ssoSecretView(ch), customerToken);
        return verification.payload() != null
                ? EmbedAccessPolicy.Assertion.valid(verification.payload())
                : EmbedAccessPolicy.Assertion.invalid(verification.rejection());
    }

    private static String readCustomerToken(String rawBody) {
        String body = rawBody == null ? "" : rawBody.trim();
        if (body.isEmpty()) {
            return "";
        }
        try {
            return JsonMappers.lenient().readTree(body).path("customerToken").asText("").trim();
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** 建客户档案；客户已停用 → 403（宿主必须先解禁）。 */
    static String ensureActiveCustomer(CustomerAccountPort customerAccountPort,
                                       EmbedChannelEntity ch,
                                       CustomerIdentityToken.Payload payload) {
        try {
            return customerAccountPort.ensure(ch.getTenantId(), payload.subject(),
                    payload.displayName(), payload.avatar());
        } catch (CustomerAccountPort.CustomerDisabledException e) {
            // plainError 恒抛（纯字符串错误信封）；下一行不可达
            plainError(ChannelCode.CUSTOMER_DISABLED, 403);
            return "";
        }
    }

    /**
     * 把渠道约束合并进访客 QA 请求体。
     * body 已由 Spring 读成 String（无读取失败分支）；坏 JSON / 非对象 → 400 "invalid json"。
     *
     * <p>写回的键名必须与 {@code QaRequests.CreateKnowledgeQARequest} 的字段名一致
     * （均为 camelCase）——写错不会报错，只会静默丢失渠道约束
     * （KB 注入失效 = 访客拿到越权检索面）。对齐由 {@code EmbedChatPayloadPatchTest} 钉住。</p>
     */
    static String patchEmbedChatPayload(String rawBody, EmbedChannelEntity ch,
            boolean agentMode) {
        ObjectNode payload;
        if (rawBody == null || rawBody.isEmpty()) {
            payload = MAPPER.createObjectNode();
        } else {
            JsonNode node;
            try {
                node = MAPPER.readTree(rawBody);
            } catch (Exception e) {
                throw BizException.of(ChannelCode.INVALID_JSON, 400);
            }
            // JSON null 视同空体；数组/标量 → "invalid json"
            if (node == null || node.isNull()) {
                payload = MAPPER.createObjectNode();
            } else if (!node.isObject()) {
                throw BizException.of(ChannelCode.INVALID_JSON, 400);
            } else {
                payload = (ObjectNode) node;
            }
        }
        payload.put("agentId", ch.getAgentId());
        payload.putArray("knowledgeBaseIds");
        // 仅当客户端给了 bool 才算 opt-in（非 bool 一律 false）
        JsonNode clientWs = payload.get("webSearchEnabled");
        payload.put("webSearchEnabled", ch.isAllowWebSearch()
                && clientWs != null && clientWs.isBoolean() && clientWs.asBoolean());
        if (!ch.isAllowFileUpload()) {
            payload.remove("images");
            payload.remove("attachmentUploads");
            payload.remove("attachmentIds");
        }
        payload.putArray("mcpServiceIds");
        payload.put("agentEnabled", agentMode);
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (Exception e) {
            throw BizException.of(ChannelCode.PREPARE_REQUEST_FAILED, 500);
        }
    }


    static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    // ── 上下文 ──

    static long currentTenant() {
        Long tid = TenantContext.currentTenantId();
        return tid == null ? 0L : tid;
    }

    /** 取当前 HTTP 请求（MockMvc/Servlet 通用）。 */
    static HttpServletRequest request0() {
        var attrs = RequestContextHolder.currentRequestAttributes();
        return ((ServletRequestAttributes) attrs).getRequest();
    }

    // ── 响应组构件 ──

    /** 组 frame-ancestors 响应：策略为空 → 无 CSP 头（部署侧 fail-open）。 */
    static ResponseEntity<Void> framePolicyResponse(Optional<String> policy) {
        if (policy.isEmpty()) {
            return ResponseEntity.ok().build();
        }
        return ResponseEntity.ok().header("Content-Security-Policy", policy.get()).build();
    }

    static <T> ResponseEntity<T> plainError(ChannelCode code, int status, Object... args) {
        throw BizException.of(code, status, args);   // 恒抛
    }

    /** 管理面错误的分派：每种 kind 映射固定业务码，BAD_REQUEST_TEXT 用错误自带的码与参数。 */
    static BizException writeMgmtError(EmbedError e) {
        return switch (e.kind) {
            case CHANNEL_NOT_FOUND -> BizException.of(ChannelCode.EMBED_CHANNEL_NOT_FOUND, 404);
            case BAD_REQUEST_TEXT -> BizException.of(e.code(), 400, e.args());
            case CHANNEL_DISABLED -> BizException.of(ChannelCode.EMBED_CHANNEL_DISABLED, 403);
            default -> BizException.of(ChannelCode.OPERATION_FAILED, 500);
        };
    }
}
