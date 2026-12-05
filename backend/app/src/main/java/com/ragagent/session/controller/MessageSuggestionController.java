package com.ragagent.session.controller;

import com.ragagent.framework.web.ApiResponse;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.session.assembler.SessionAssembler;
import com.ragagent.session.controller.vo.MessageSuggestionRespVo;
import com.ragagent.session.dto.MessageSuggestionResponse;
import com.ragagent.session.dto.suggestion.EnsureSuggestionsRequest;
import com.ragagent.session.dto.suggestion.SuggestionEventRequest;
import com.ragagent.session.qa.suggestion.MessageSuggestionRequestService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 追问建议 HTTP 层。
 *
 * <h2>响应形态（裸对象，无 {"data","success"} 信封）</h2>
 * <ul>
 * <li>Ensure：裸 {@code MessageSuggestionSet}，集合进入 generating 态时是 <b>202</b>；</li>
 * <li>Get：同上恒 200；</li>
 * <li>RecordEvent：<b>200</b> + {@code ApiResponse} 外壳（无业务数据）。</li>
 * </ul>
 *
 * <p>用例本体（绑定、消毒、错误映射）在 {@link MessageSuggestionRequestService} 的
 * 双面门面（{@code ensureFollowUpsBody}/{@code getFollowUpsSanitized}/{@code recordEventBody}）
 * ——HTTP 面与 embed 委托面共用；writeError 的子串映射顺序语义见该类。</p>
 */
@RestController
@ApiResult
@Tag(name = "Session")
public class MessageSuggestionController {

    private final MessageSuggestionRequestService suggestionFacade;

    public MessageSuggestionController(MessageSuggestionRequestService suggestionFacade) {
        this.suggestionFacade = suggestionFacade;
    }

    /**
     * ⚠️ 请求体<b>只在非空时解析</b>——空 body 合法
     * （regenerate=false），但畸形 JSON → 400 固定文案 "invalid request body"
     * （不是解析器原文，与其他端点不同）。
     */
    @PostMapping("/api/admin/v1/sessions/{sessionId}/messages/{messageId}/suggestions")
    public ResponseEntity<MessageSuggestionRespVo> ensure(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("messageId") String messageId,
            @RequestBody(required = false) EnsureSuggestionsRequest request) {
        var set = suggestionFacade.ensureFollowUps(sessionId, messageId, request);
        return ResponseEntity.status(MessageSuggestionRequestService.statusFor(set))
                .body(SessionAssembler.INSTANCE.toSuggestionVo(MessageSuggestionResponse.from(set)));
    }

    /**
     * GET 同时注册在 :session_id 与 :id 两个通配下
     * （router 两种写法并存），Spring 用双 pattern 表达同一件事。
     */
    @GetMapping({"/api/admin/v1/sessions/{sessionId}/messages/{messageId}/suggestions",
            "/api/admin/v1/sessions/{id}/messages/{messageId}/suggestions"})
    public ResponseEntity<MessageSuggestionRespVo> get(
            @PathVariable(value = "sessionId", required = false) String sessionId,
            @PathVariable(value = "id", required = false) String idFallback,
            @PathVariable("messageId") String messageId) {
        String sid = sessionId == null || sessionId.isEmpty() ? idFallback : sessionId;
        var set = suggestionFacade.getFollowUpsSanitized(sid, messageId);
        return ResponseEntity.status(MessageSuggestionRequestService.statusFor(set))
                .body(SessionAssembler.INSTANCE.toSuggestionVo(MessageSuggestionResponse.from(set)));
    }

    /**
     * 成功是 <b>200</b> + {@code ApiResponse} 外壳（无业务数据）；
     * 解析失败（含空 body、required 字段缺失）→ 400 固定文案 "invalid request body"。
     */
    @PostMapping("/api/admin/v1/sessions/{sessionId}/suggestion-events")
    public ApiResponse<Void> recordEvent(
            @PathVariable("sessionId") String sessionId,
            @RequestBody(required = false) SuggestionEventRequest request) {
        suggestionFacade.recordEvent(sessionId, request);
        return ApiResponse.ok();   // 200 + 外壳（空体与「外壳恒存在」冲突）
    }
}
