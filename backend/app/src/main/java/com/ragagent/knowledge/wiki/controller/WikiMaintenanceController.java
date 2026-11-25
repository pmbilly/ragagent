package com.ragagent.knowledge.wiki.controller;

import static com.ragagent.knowledge.wiki.controller.WikiErrorMapper.errText;
import static com.ragagent.knowledge.wiki.controller.WikiErrorMapper.internal;
import static com.ragagent.knowledge.wiki.controller.WikiErrorMapper.message;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.q;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.requiredFieldErrors;
import static com.ragagent.knowledge.wiki.controller.WikiRequestBinder.sanitize;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.knowledge.api.kb.KnowledgeBaseLookup;
import com.ragagent.knowledge.wiki.domain.WikiPageIssue;
import com.ragagent.knowledge.wiki.domain.issue.WikiLintReport;
import com.ragagent.knowledge.wiki.service.page.WikiLintService;
import com.ragagent.knowledge.wiki.service.page.WikiPageService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 检索维护面与问题面的端点执行体：重建链接、体检、自动修复、问题列表与状态流转。
 */
@RestController
@ApiResult
@RequestMapping("/api/v1/knowledgebase/{kbId}/wiki")
@Tag(name = "Wiki")
public class WikiMaintenanceController {

    private final WikiPageService wikiService;
    private final WikiLintService lintService;
    private final WikiKbAccessGuard kbGuard;
    private final ObjectMapper json;

    public WikiMaintenanceController(WikiPageService wikiService,
                                     WikiLintService lintService,
                                     KnowledgeBaseLookup kbLookup,
                                     ObjectMapper json) {
        this.wikiService = wikiService;
        this.lintService = lintService;
        this.kbGuard = new WikiKbAccessGuard(kbLookup);
        this.json = json;
    }

    /** 重建链接——写端点（创建者/Admin+ + KB 写权限）。 */
    @PostMapping("/rebuild-links")
    public ResponseEntity<?> rebuildLinks(@PathVariable("kbId") String kbId) {
        kbGuard.requireWikiKB(kbId, true);
        try {
            wikiService.rebuildLinks(kbId);
        } catch (RuntimeException e) {
            throw internal(errText(e));
        }
        return ResponseEntity.ok(message("Links rebuilt successfully"));
    }

    /**
     * 体检——读端点（Viewer+ 角色 + KB 读权限）。
     *
     * <p>⚠️ 报告里的 {@code issues} 在"零问题"时是 JSON {@code null}（不是空数组），
     * 由 {@code WikiLintReport} 的 {@code @JsonInclude(ALWAYS)} + 服务层共同保证。</p>
     */
    @GetMapping("/lint")
    public ResponseEntity<?> lint(@PathVariable("kbId") String kbId) {
        kbGuard.requireWikiKB(kbId, false);
        WikiLintReport report;
        try {
            report = lintService.runLint(kbId);
        } catch (RuntimeException e) {
            throw internal(errText(e));
        }
        return ResponseEntity.ok(report);
    }

    /**
     * 自动修复——写端点（创建者/Admin+ + KB 写权限）。
     * 响应 {@code {"fixed":N,"message":"Auto-fixed N issues"}}（字母序：fixed &lt; message）。
     */
    @PostMapping("/auto-fix")
    public ResponseEntity<?> autoFix(@PathVariable("kbId") String kbId) {
        kbGuard.requireWikiKB(kbId, true);
        int fixed;
        try {
            fixed = lintService.autoFix(kbId);
        } catch (RuntimeException e) {
            throw internal(errText(e));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fixed", fixed);
        body.put("message", "Auto-fixed " + fixed + " issues");
        return ResponseEntity.ok(body);
    }

    /** 问题列表——读端点（Viewer+ 角色 + KB 读权限）；响应是<b>裸数组</b>。 */
    @GetMapping("/issues")
    public ResponseEntity<?> listIssues(@PathVariable("kbId") String kbId, HttpServletRequest request) {
        kbGuard.requireWikiKB(kbId, false);

        List<WikiPageIssue> issues;
        try {
            issues = wikiService.listIssues(kbId, q(request, "slug"), q(request, "status"));
        } catch (RuntimeException e) {
            throw internal(errText(e));
        }
        return ResponseEntity.ok(issues);
    }

    /**
     * 更新问题状态——写端点（创建者/Admin+ + KB 写权限）。
     *
     * <p>⚠️ 这里的请求体按<b>匿名结构</b>校验：报错的 Key 不带结构体前缀
     * （{@code Key: 'Status' ...}），与具名结构的
     * {@code Key: 'WikiPageMoveRequest.Slug' ...} 不同。</p>
     */
    @PutMapping("/issues/{issueId}/status")
    public ResponseEntity<?> updateIssueStatus(@PathVariable("kbId") String kbId,
                                               @PathVariable("issueId") String issueIdParam,
                                               @RequestBody(required = false) String rawBody) {
        kbGuard.requireWikiKB(kbId, true);

        String issueId = sanitize(issueIdParam);
        if (issueId.isEmpty()) {
            throw BizException.badRequest("Issue ID is required");
        }

        JsonNode node = WikiRequestBinder.readJsonBody(json, rawBody);
        String bindingErrors = requiredFieldErrors(node, "Status");
        if (bindingErrors != null) {
            throw BizException.badRequest(
                    "Invalid request body: " + bindingErrors);
        }
        String status = node.path("status").asText();

        if (!"pending".equals(status) && !"ignored".equals(status) && !"resolved".equals(status)) {
            throw BizException.badRequest(
                    "Invalid status. Must be pending, ignored, or resolved");
        }

        try {
            wikiService.updateIssueStatus(issueId, status);
        } catch (RuntimeException e) {
            throw internal(errText(e));
        }
        return ResponseEntity.ok(message("Issue status updated successfully"));
    }
}
