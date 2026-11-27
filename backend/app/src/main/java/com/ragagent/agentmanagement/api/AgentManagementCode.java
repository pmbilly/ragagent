package com.ragagent.agentmanagement.api;

import com.ragagent.framework.error.DomainCode;

/**
 * agentmanagement 域业务码（模块号 013）：智能体 CRUD、建议问题配置校验、
 * 技能目录管理。
 */
public enum AgentManagementCode implements DomainCode {

    // ── 智能体 ──

    /** 400 tagScopes must be valid JSON */
    TAG_SCOPES_INVALID(1001013001, 400, 1000),
    /** 400 Agent ID cannot be empty（控制器面） */
    AGENT_ID_REQUIRED(1001013002, 400, 1000),
    /** 400 agent ID cannot be empty（服务面） */
    AGENT_ID_REQUIRED_LOWER(1001013003, 400, 1000),
    /** 400 Invalid request parameters（details 为绑定/校验细节） */
    INVALID_REQUEST_PARAMETERS(1001013004, 400, 1000),
    /** 403 API key scope does not allow agents that use all knowledge bases */
    API_KEY_SCOPE_ALL_KB(1001013005, 403, 1002),
    /** 403 must own the resource or have the required role */
    OWNERSHIP_REQUIRED(1001013006, 403, 1002),
    /** 404 Agent not found */
    AGENT_NOT_FOUND(1001013007, 404, 1003),
    /** 400 agent name is required */
    AGENT_NAME_REQUIRED(1001013008, 400, 1000),
    /** 403 Cannot modify built-in agent */
    BUILTIN_MODIFY_DENIED(1001013009, 403, 1002),
    /** 403 Cannot delete built-in agent */
    BUILTIN_DELETE_DENIED(1001013010, 403, 1002),

    // ── 建议问题配置校验 ──

    /** 400 starter suggestion count must be between 1 and 8 */
    SUGGESTION_STARTERS_COUNT(1001013011, 400, 1000),
    /** 400 follow-up suggestion count must be between 1 and 5 */
    SUGGESTION_FOLLOWUPS_COUNT(1001013012, 400, 1000),
    /** 400 follow-up max_context_turns must be between 1 and 5 */
    SUGGESTION_MAX_CONTEXT_TURNS(1001013013, 400, 1000),
    /** 400 invalid starter suggestion mode {0} */
    SUGGESTION_STARTERS_MODE(1001013014, 400, 1000),
    /** 400 invalid follow-up suggestion mode {0} */
    SUGGESTION_FOLLOWUPS_MODE(1001013015, 400, 1000),
    /** 400 starter suggestion {0} cannot be empty */
    SUGGESTION_STARTER_EMPTY(1001013016, 400, 1000),
    /** 400 starter suggestion {0} exceeds 200 characters */
    SUGGESTION_STARTER_TOO_LONG(1001013017, 400, 1000),
    /** 400 follow-up additional_instruction exceeds 2000 characters */
    SUGGESTION_INSTRUCTION_TOO_LONG(1001013018, 400, 1000),
    /** 400 invalid follow-up suggestion category {0} */
    SUGGESTION_CATEGORY_INVALID(1001013019, 400, 1000),

    // ── 技能目录 ──

    /** 400 request body is required */
    REQUEST_BODY_REQUIRED(1001013020, 400, 1000),
    /** 400 invalid skill configuration（details 为解析器原文） */
    SKILL_INVALID(1001013021, 400, 1000),
    /** 409 skill slug already exists in this workspace（details 含 slug） */
    SKILL_SLUG_CONFLICT(1001013022, 409, 1005),
    /** 409 skill name already exists in this workspace（details 含名称） */
    SKILL_NAME_CONFLICT(1001013023, 409, 1005),
    /** 409 skill is referenced by {0} agent(s); rename would make them lose the skill */
    SKILL_RENAME_REFERENCED(1001013024, 409, 1005),
    /** 403 platform builtin skills are read-only for workspace admins */
    SKILL_PLATFORM_READ_ONLY(1001013025, 403, 1002),
    /** 409 skill is referenced by {0} agent(s); pass force=true to delete anyway */
    SKILL_DELETE_REFERENCED(1001013026, 409, 1005),
    /** 404 file not found in skill: {0} */
    SKILL_FILE_NOT_FOUND(1001013027, 404, 1003),
    /** 401 tenant context is required to create a skill */
    SKILL_TENANT_REQUIRED(1001013028, 401, 1001),
    /** 404 skill not found */
    SKILL_NOT_FOUND(1001013029, 404, 1003);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    AgentManagementCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
