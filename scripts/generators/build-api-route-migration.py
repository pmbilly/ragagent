#!/usr/bin/env python3
"""WP1 引导生成器：从 OpenAPI 快照 + 重建计划映射规则生成 REST 三组迁移台账初版。

非守卫——台账的唯一权威是 scripts/baselines/api-route-migration.json；各域 WP 迁移时直接改台账。
重新生成仅用于审计规则表与台账的一致性，不得覆盖手工登记的结果。

open 面构成规则（REST 三组 API 实施方案 §4.1，逐条依据写入 notes）：
  1. rebuild 文档明确双挂（rebuild-06 agents/mcp-services/memory；rebuild-03 models、system/info）；
  2. rebuild-09 MCP 消费清单逐项提供 open；
  3. rebuild 文档明确「仅 admin」的（rebuild-04 知识全 admin、rebuild-08 会话/消息/steer 等、
     rebuild-06 skills/favorites/mcp-approvals）→ 不开 open，既有 API-Key 策略收敛在 notes 记录；
  4. 其余有既有 API-Key 策略（APIKeyRoutePolicies.registerGin）且文档未限制的 → 保留 open
     （能力保留，不静默撤销）。

依据：docs/blueprint/plans/2026-11-10-rebuild-03~09 各「旧接口到新接口」表。
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
SNAPSHOT = ROOT / "backend/app/src/test/resources/contracts/openapi-snapshot.json"
POLICIES = ROOT / ("backend/app/src/main/java/com/ragagent/config/route/"
                   "APIKeyRoutePolicies.java")
MATRIX = ROOT / "scripts/baselines/api-route-migration.json"

A = "/api/admin/v1"
V = "/api/v1"
O = "/api/open/v1"

HTTP_METHODS = ("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD")


def load_snapshot_ops() -> list[tuple[str, str]]:
    snap = json.loads(SNAPSHOT.read_text(encoding="utf-8"))
    ops = []
    for path, methods in snap["paths"].items():
        for m in methods:
            if m.lower() in {x.lower() for x in HTTP_METHODS}:
                ops.append((m.upper(), path))
    return sorted(ops, key=lambda x: x[1])


def load_apikey_policies() -> set[tuple[str, tuple[str | None, ...]]]:
    """提取 APIKeyRoutePolicies.registerGin 的 (METHOD, gin 路径形状)。"""
    text = POLICIES.read_text(encoding="utf-8")
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"//[^\n]*", "", text)
    out = set()
    for m, path in re.findall(r'registerGin\("([A-Z]+)",\s*"([^"]+)"', text):
        shape = tuple(None if seg.startswith(":") else seg for seg in path.split("/"))
        out.add((m, shape))
    return out


def shape(path: str) -> tuple[str | None, ...]:
    return tuple(None if (seg.startswith("{") and seg.endswith("}")) else seg
                 for seg in path.split("/"))


def gin_shape_to_spring(gin_shape: tuple[str | None, ...]) -> bool:
    return True  # 形状归一后直接比较，参数名无关


def policy_covers(policies, method: str, path: str) -> bool:
    sig = shape(path)
    for m, s in policies:
        if m == method and s == sig:
            return True
    return False


# ---------------------------------------------------------------------------
# 域/控制器/消费方（家族级；WP 迁移时逐 op 精确化）
# ---------------------------------------------------------------------------
# (前缀, 域, 控制器, 前端消费方) —— 前缀按最长匹配优先。
FAMILIES: list[tuple[str, str, str, list[str]]] = [
    ("/api/v1/agents/{id}/im-channels", "channel", "ImChannelController",
     ["frontend/packages/chat-kit/src/api/embed/index.ts"]),
    ("/api/v1/agents/{id}/embed-channels", "channel", "EmbedChannelManagementController",
     ["frontend/packages/chat-kit/src/api/embed/index.ts"]),
    ("/api/v1/agent/", "mcp-approval", "AgentToolApprovalController",
     ["frontend/packages/chat-kit/src/api/mcp-approval.ts"]),
    ("/api/v1/agents", "agent", "AgentController",
     ["frontend/apps/console/src/api/agent/index.ts", "mcp-server"]),
    ("/api/v1/skills", "skill", "SkillController",
     ["frontend/apps/console/src/api/skills.ts"]),
    ("/api/v1/auth/", "auth", "AuthController",
     ["frontend/apps/console/src/api/auth/", "frontend/apps/console/src/stores/auth.ts"]),
    ("/api/v1/me/invitations", "tenant", "TenantInvitationController",
     ["frontend/apps/console/src/api/tenant/"]),
    ("/api/v1/tenants/{id}/api-keys", "auth", "TenantAPIKeyController",
     ["frontend/apps/console/src/api/tenant/"]),
    ("/api/v1/tenants/{id}/api-principal", "auth", "TenantAPIPrincipalController",
     ["frontend/apps/console/src/api/tenant/"]),
    ("/api/v1/tenants/{id}/audit-log", "audit", "AuditLogController",
     ["frontend/apps/console/src/api/tenant/"]),
    ("/api/v1/tenants", "tenant", "TenantCatalogController",
     ["frontend/apps/console/src/api/tenant/"]),
    ("/api/v1/system/admin/api-keys", "auth", "SystemAPIKeyController",
     ["frontend/apps/console/src/api/system/"]),
    ("/api/v1/system", "system", "SystemController",
     ["frontend/apps/console/src/api/system/"]),
    ("/api/v1/customers", "customer", "CustomerAdminController",
     ["frontend/apps/console/src/api/customer-admin/index.ts"]),
    ("/api/v1/initialization", "model", "InitializationController",
     ["frontend/apps/console/src/api/initialization/"]),
    ("/api/v1/models/ollama", "model", "ModelOllamaController",
     ["frontend/apps/console/src/api/model/"]),
    ("/api/v1/models", "model", "ModelController",
     ["frontend/apps/console/src/api/model/", "mcp-server"]),
    ("/api/v1/storage-backends", "storage", "StorageBackendController",
     ["frontend/apps/console/src/api/storage-backend.ts"]),
    ("/api/v1/storage/", "storage", "StorageEngineController",
     ["frontend/apps/console/src/api/storage-backend.ts"]),
    ("/api/v1/files/presigned", "storage", "FileProxyController",
     ["frontend/apps/console/src/api/", "frontend/packages/chat-kit/src/api/knowledge-media.ts"]),
    ("/api/v1/vector-stores", "vector-store", "VectorStoreController",
     ["frontend/apps/console/src/api/vector-store.ts"]),
    ("/api/v1/web-search-providers", "websearch", "WebSearchProviderController",
     ["frontend/apps/console/src/api/web-search-provider.ts"]),
    ("/api/v1/web-search/providers", "websearch", "WebSearchProviderController", []),
    ("/api/v1/knowledge-bases/{id}/faq", "knowledge", "FaqController",
     ["frontend/apps/console/src/api/knowledge-base/"]),
    ("/api/v1/knowledge-bases/{id}/knowledge", "knowledge", "KnowledgeController",
     ["frontend/apps/console/src/api/knowledge-base/", "mcp-server"]),
    ("/api/v1/knowledge-bases/{id}/tags", "knowledge", "KnowledgeTagController",
     ["frontend/apps/console/src/api/knowledge-base/"]),
    ("/api/v1/knowledge-bases/{id}/files", "knowledge", "KnowledgeBaseFileProxyController",
     ["frontend/packages/chat-kit/src/api/knowledge-media.ts"]),
    ("/api/v1/knowledge-bases/{id}/hybrid-search", "knowledge", "KnowledgeBaseController",
     ["frontend/apps/console/src/api/retrieval.ts", "mcp-server"]),
    ("/api/v1/knowledge-bases/{id}", "knowledge", "KnowledgeBaseController",
     ["frontend/apps/console/src/api/knowledge-base/"]),
    ("/api/v1/knowledge-bases", "knowledge", "KnowledgeBaseController",
     ["frontend/apps/console/src/api/knowledge-base/", "mcp-server"]),
    ("/api/v1/faq/import", "knowledge", "FaqController",
     ["frontend/apps/console/src/api/knowledge-base/"]),
    ("/api/v1/chunks", "knowledge", "ChunkController",
     ["frontend/apps/console/src/api/knowledge-base/", "mcp-server"]),
    ("/api/v1/chunker", "knowledge", "ChunkerPreviewController",
     ["frontend/apps/console/src/api/chunker/"]),
    ("/api/v1/knowledge/", "knowledge", "KnowledgeController",
     ["frontend/apps/console/src/api/knowledge-base/", "mcp-server"]),
    ("/api/v1/knowledge-search", "session", "KnowledgeQaController",
     ["frontend/apps/console/src/api/retrieval.ts"]),
    ("/api/v1/knowledge-chat", "session", "KnowledgeQaController",
     ["frontend/packages/chat-kit/src/api/chat/index.ts", "mcp-server"]),
    ("/api/v1/agent-chat", "session", "KnowledgeQaController",
     ["frontend/packages/chat-kit/src/api/chat/index.ts", "mcp-server"]),
    ("/api/v1/knowledgebase/{kbId}/wiki", "wiki", "WikiPageController",
     ["frontend/apps/console/src/api/wiki/index.ts", "mcp-server"]),
    ("/api/v1/datasource", "datasource", "DataSourceController",
     ["frontend/apps/console/src/api/datasource/"]),
    ("/api/v1/mcp-services/{id}/credentials", "mcp", "McpCredentialsController",
     ["frontend/apps/console/src/api/mcp-service.ts"]),
    ("/api/v1/mcp-services/{id}/tool-approvals", "mcp", "McpServiceController",
     ["frontend/apps/console/src/api/mcp-service.ts"]),
    ("/api/v1/mcp-services", "mcp", "McpServiceController",
     ["frontend/apps/console/src/api/mcp-service.ts", "mcp-server"]),
    ("/api/v1/mcp-oauth/callback", "mcp", "McpOAuthController",
     ["frontend/packages/chat-kit/src/api/mcp-approval.ts"]),
    ("/api/v1/memory", "memory", "MemoryController",
     ["frontend/apps/console/src/api/memory.ts", "mcp-server"]),
    ("/api/v1/messages", "session", "MessageController",
     ["frontend/apps/console/src/api/chat-history.ts"]),
    ("/api/v1/sessions/continue-stream", "session", "SessionStreamController",
     ["frontend/packages/chat-kit/src/api/chat/streame.test.ts"]),
    ("/api/v1/sessions", "session", "SessionController",
     ["frontend/packages/chat-kit/src/api/chat/", "frontend/apps/console/src/api/chat/"]),
    ("/api/v1/user/favorites", "favorite", "UserFavoriteController",
     ["frontend/apps/console/src/api/user-favorites.ts"]),
    ("/api/v1/im-channels", "channel", "ImChannelController",
     ["frontend/apps/console/src/api/embed/"]),
    ("/api/v1/im/callback", "channel", "ImCallbackController", []),
    ("/api/v1/embed-channels", "channel", "EmbedChannelManagementController",
     ["frontend/apps/console/src/api/embed/", "frontend/apps/console/src/views/"]),
    ("/api/v1/embed/{channelId}/", "channel", "EmbedChannelPublicController",
     ["frontend/packages/chat-kit/src/api/embed/index.ts", "frontend/apps/widget/"]),
    ("/api/v1/embed-frame-policy", "channel", "EmbedChannelManagementController",
     ["frontend/nginx.conf"]),
    ("/api/v1/wechat", "channel", "ImChannelController", []),
    ("/api/v1/files", "storage", "FileProxyController",
     ["frontend/apps/console/src/api/", "frontend/packages/chat-kit/src/api/knowledge-media.ts"]),
    ("/files", "storage", "FileProxyController", []),
    ("/health", "infrastructure", "HealthController", []),
    ("/r/{token}", "storage", "FileProxyController", []),
]

FAMILY_MAP = {prefix: (domain, controller, consumers)
              for prefix, domain, controller, consumers in FAMILIES}


def family_of(path: str) -> tuple[str, str, list[str]]:
    best = None
    for prefix, (domain, controller, consumers) in FAMILY_MAP.items():
        # 前缀中的 {var} 段与任意段匹配
        p_segs = prefix.split("/")
        t_segs = path.split("/")
        if len(t_segs) < len(p_segs):
            continue
        ok = True
        for i, seg in enumerate(p_segs):
            if seg == "":
                continue  # 尾斜杠产生的空段
            if seg.startswith("{"):
                continue
            if seg != t_segs[i]:
                ok = False
                break
        if ok and (best is None or len(prefix) > len(best[0])):
            best = (prefix, domain, controller, consumers)
    if best is None:
        return ("unknown", "UnknownController", [])
    return best[1], best[2], best[3]


# ---------------------------------------------------------------------------
# 特殊映射（改名/方法变化/删除/合并）—— 依据 rebuild-03~08
# ---------------------------------------------------------------------------
# (method, legacy) -> dict(new=[(method, new_path)], delete=bool, shape=bool, note=str)
SPECIAL: dict[tuple[str, str], dict] = {
    # ---- auth（rebuild-03）----
    ("GET", f"{V}/auth/validate"): dict(delete=True, note="删除：Sa-Token 会话自证，前端 validateToken 改调 GET /auth/me（rebuild-03 §1.4）"),
    ("GET", f"{V}/auth/oidc/start"): dict(delete=True, note="删除：state 由 GET /auth/oidc/url 生成（rebuild-03 §1.4）"),
    ("POST", f"{V}/auth/switch-tenant"): dict(new=[("POST", f"{A}/auth/session/tenant")], note="决定二.2：独立会话端点，旧 token 立即失效"),
    # ---- tenant（rebuild-03）----
    ("GET", f"{V}/tenants/kv/{{key}}"): dict(new=[("GET", f"{A}/tenants/{{id}}/config/{{section}}")], shape=True, note="KV 换具名配置子资源，section∈retrieval/parser/websearch/memory/chat-history/api-principal（决定二.1）；其中 prompt-templates 键迁 GET /prompt-templates（system 域），storage-engine-config 键删除（前端改读 GET /storage-backends）"),
    ("PUT", f"{V}/tenants/kv/{{key}}"): dict(new=[("PUT", f"{A}/tenants/{{id}}/config/{{section}}")], shape=True, note="同上"),
    ("GET", f"{V}/tenants/{{id}}/api-keys"): dict(new=[("GET", f"{A}/tenants/{{id}}/open-api-keys")], note="资源改名 open-api-keys，响应加 configuredFields"),
    ("POST", f"{V}/tenants/{{id}}/api-keys"): dict(new=[("POST", f"{A}/tenants/{{id}}/open-api-keys")], note="资源改名 open-api-keys"),
    ("PUT", f"{V}/tenants/{{id}}/api-keys/{{keyId}}"): dict(new=[("PUT", f"{A}/tenants/{{id}}/open-api-keys/{{keyId}}")], note="资源改名 open-api-keys"),
    ("DELETE", f"{V}/tenants/{{id}}/api-keys/{{keyId}}"): dict(new=[("DELETE", f"{A}/tenants/{{id}}/open-api-keys/{{keyId}}")], note="资源改名 open-api-keys"),
    ("GET", f"{V}/tenants/{{id}}/api-principal-config"): dict(new=[("GET", f"{A}/tenants/{{id}}/config/api-principal")], note="配置段并入 config 子资源"),
    ("PUT", f"{V}/tenants/{{id}}/api-principal-config"): dict(new=[("PUT", f"{A}/tenants/{{id}}/config/api-principal")], note="配置段并入 config 子资源"),
    ("POST", f"{V}/tenants/{{id}}/api-principal-test-token"): dict(new=[("POST", f"{A}/tenants/{{id}}/api-principal/test-token")], note="配置段并入 config 子资源"),
    ("GET", f"{V}/tenants/{{id}}/audit-log"): dict(new=[("GET", f"{A}/tenants/{{id}}/audit-logs")], note="复数化（rebuild-03 audit）"),
    # ---- system（rebuild-03）----
    ("POST", f"{V}/system/admin/promote"): dict(new=[("POST", f"{A}/system/users/{{id}}/system-admin")], shape=True, note="动作资源化；promote/revoke 并入同一资源，撤销方式 WP3 与发起者核对"),
    ("POST", f"{V}/system/admin/revoke"): dict(new=[("POST", f"{A}/system/users/{{id}}/system-admin")], shape=True, note="动作资源化；与 promote 并入同一资源"),
    ("GET", f"{V}/system/admin/list"): dict(new=[("GET", f"{A}/system/users")], note="系统管理员列表并入用户列表"),
    ("POST", f"{V}/system/admin/users/reset-password"): dict(new=[("POST", f"{A}/system/users/{{id}}/password-resets")], shape=True, note="动作资源化"),
    ("POST", f"{V}/system/admin/users/create"): dict(new=[("POST", f"{A}/system/users")], note="动作资源化"),
    ("GET", f"{V}/system/admin/settings"): dict(new=[("GET", f"{A}/system/settings")], note="admin 段删除"),
    ("GET", f"{V}/system/admin/settings/{{key}}"): dict(new=[("GET", f"{A}/system/settings/{{key}}")], note="admin 段删除"),
    ("PUT", f"{V}/system/admin/settings/{{key}}"): dict(new=[("PUT", f"{A}/system/settings/{{key}}")], note="admin 段删除"),
    ("DELETE", f"{V}/system/admin/settings/{{key}}"): dict(new=[("DELETE", f"{A}/system/settings/{{key}}")], note="admin 段删除"),
    ("GET", f"{V}/system/admin/runtime/queues"): dict(new=[("GET", f"{A}/system/runtime-queues")], note="平台运维面收敛（决定二.4）"),
    ("GET", f"{V}/system/admin/runtime/queues/{{queue}}/tasks"): dict(new=[("GET", f"{A}/system/runtime-queues/{{queue}}/tasks")], note="平台运维面收敛"),
    ("POST", f"{V}/system/admin/runtime/queues/{{queue}}/tasks/{{taskId}}/actions/{{action}}"): dict(new=[("POST", f"{A}/system/runtime-queues/{{queue}}/tasks/{{taskId}}/actions")], note="动作 {action} 移入请求体"),
    ("DELETE", f"{V}/system/admin/runtime/queues/{{queue}}/archived"): dict(new=[("DELETE", f"{A}/system/runtime-queues/{{queue}}/tasks/archived")], note="平台运维面收敛"),
    ("POST", f"{V}/system/admin/tenants/apply-default-storage-quota"): dict(new=[("POST", f"{A}/system/tenants/storage-quota-defaults")], note="文档标机械，路径实际改写"),
    ("GET", f"{V}/system/admin/audit-log"): dict(new=[("GET", f"{A}/system/audit-logs")], note="admin 段删除；平台流固定 tenant_id=0"),
    ("GET", f"{V}/system/admin/api-keys"): dict(new=[("GET", f"{A}/system/platform-api-keys")], note="平台 Key 独立资源"),
    ("POST", f"{V}/system/admin/api-keys"): dict(new=[("POST", f"{A}/system/platform-api-keys")], note="平台 Key 独立资源"),
    ("DELETE", f"{V}/system/admin/api-keys/{{keyId}}"): dict(new=[("DELETE", f"{A}/system/platform-api-keys/{{keyId}}")], note="平台 Key 独立资源"),
    # ---- initialization（rebuild-03）----
    ("GET", f"{V}/initialization/config/{{kbId}}"): dict(delete=True, note="删除：归 rebuild-04 知识库配置"),
    ("PUT", f"{V}/initialization/config/{{kbId}}"): dict(delete=True, note="删除：归 rebuild-04 知识库配置"),
    ("POST", f"{V}/initialization/remote/check"): dict(new=[("POST", f"{A}/system/model-probes")], note="五端点合一，kind=CHAT"),
    ("POST", f"{V}/initialization/embedding/test"): dict(new=[("POST", f"{A}/system/model-probes")], note="五端点合一，kind=EMBEDDING"),
    ("POST", f"{V}/initialization/rerank/check"): dict(new=[("POST", f"{A}/system/model-probes")], note="五端点合一，kind=RERANK"),
    ("POST", f"{V}/initialization/asr/check"): dict(new=[("POST", f"{A}/system/model-probes")], note="五端点合一，kind=ASR"),
    ("POST", f"{V}/initialization/multimodal/test"): dict(new=[("POST", f"{A}/system/model-probes")], note="五端点合一，kind=MULTIMODAL"),
    ("POST", f"{V}/initialization/extract/text-relation"): dict(new=[("POST", f"{A}/system/extraction-probes")], note="三端点合一，kind=TEXT_RELATION"),
    ("POST", f"{V}/initialization/extract/fabri-tag"): dict(new=[("POST", f"{A}/system/extraction-probes")], note="三端点合一，kind=FABRI_TAG"),
    ("POST", f"{V}/initialization/extract/fabri-text"): dict(new=[("POST", f"{A}/system/extraction-probes")], note="三端点合一，kind=FABRI_TEXT"),
    # ---- models/ollama（rebuild-03 复数化）----
    ("GET", f"{V}/models/ollama/download/progress/{{taskId}}"): dict(new=[("GET", f"{A}/models/ollama/downloads/{{taskId}}")], note="复数化收敛 6→5"),
    ("GET", f"{V}/models/ollama/download/tasks"): dict(new=[("GET", f"{A}/models/ollama/downloads")], note="复数化"),
    ("POST", f"{V}/models/ollama/models/check"): dict(new=[("POST", f"{A}/models/ollama/models/checks")], note="复数化"),
    ("POST", f"{V}/models/ollama/models/download"): dict(new=[("POST", f"{A}/models/ollama/downloads")], note="下载路径复数化"),
    # ---- storage（rebuild-03）----
    ("GET", f"{V}/storage-backends/types"): dict(new=[("GET", f"{A}/storage-backends/provider-types")], note="types 改 provider-types（决定二.3）"),
    ("GET", f"{V}/storage/engine-status"): dict(new=[("GET", f"{A}/system/storage-engine")], note="与系统信息同组"),
    ("POST", f"{V}/storage/engine-check"): dict(new=[("POST", f"{A}/system/storage-engine/checks")], note="与系统信息同组"),
    ("GET", f"{V}/files/presigned"): dict(new=[("GET", f"{A}/files/{{handle}}/signed-url")], shape=True, note="后台签名端点；HEAD 同径（新端点只标 GET）"),
    ("HEAD", f"{V}/files/presigned"): dict(new=[("GET", f"{A}/files/{{handle}}/signed-url")], shape=True, note="HEAD 并入 GET（新端点只标 GET）"),
    ("GET", f"{V}/files/presigned-preview"): dict(delete=True, note="删除：无对应公开诊断入口（rebuild-03 §1.14）"),
    ("HEAD", f"{V}/files/presigned-preview"): dict(delete=True, note="同上"),
    ("GET", f"{V}/storage-backends"): dict(new=[("GET", f"{A}/storage-backends")], note="机械换前缀"),
    # ---- vector-store / websearch（rebuild-03）----
    ("GET", f"{V}/vector-stores/types"): dict(new=[("GET", f"{A}/vector-stores/engine-types")], note="types 改 engine-types（决定二.6）"),
    ("GET", f"{V}/web-search-providers/types"): dict(new=[("GET", f"{A}/web-search-providers/provider-types")], note="types 改 provider-types"),
    ("GET", f"{V}/web-search/providers"): dict(delete=True, note="独立路由删除并入列表端点；旧路由刻意未登记 API-Key 策略"),
    # ---- knowledge-bases（rebuild-04）----
    ("POST", f"{V}/knowledge-bases/copy"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/copy")], shape=True, note="ID 进资源层级，body 只留 targetId"),
    ("GET", f"{V}/knowledge-bases/copy/progress/{{taskId}}"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/copy-tasks/{{taskId}}")], shape=True, note="进度写 knowledge_task_progress"),
    ("PUT", f"{V}/knowledge-bases/{{id}}/pin"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/pin")], note="动作接口用 POST"),
    ("GET", f"{V}/knowledge-bases/{{id}}/files/signed-url"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/files/signed-url")], note="设计决定二.3：参数移进 body {filePath}"),
    ("GET", f"{V}/knowledge-bases/{{id}}/hybrid-search"): dict(delete=True, note="删除 GET 双路由（设计决定二.1）"),
    ("POST", f"{V}/knowledge-bases/{{id}}/knowledge/file"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/documents")], note="资源名复数；上传即 documents 基路径"),
    ("POST", f"{V}/knowledge-bases/{{id}}/knowledge/url"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/documents/url")], note="资源名复数"),
    ("POST", f"{V}/knowledge-bases/{{id}}/knowledge/manual"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/documents/manual")], note="资源名复数"),
    ("GET", f"{V}/knowledge-bases/{{id}}/knowledge"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/documents")], note="资源名复数"),
    ("DELETE", f"{V}/knowledge-bases/{{id}}/knowledge"): dict(new=[("DELETE", f"{A}/knowledge-bases/{{id}}/documents")], note="资源名复数"),
    ("GET", f"{V}/knowledge-bases/{{id}}/knowledge/folders"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/documents/folders")], note="资源名复数"),
    ("PUT", f"{V}/knowledge-bases/{{id}}/knowledge/folders"): dict(new=[("PUT", f"{A}/knowledge-bases/{{id}}/documents/folders")], note="资源名复数"),
    ("POST", f"{V}/knowledge-bases/{{id}}/faq/entries"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/faq-entries")], note="连字符改名，entryId number→string"),
    ("GET", f"{V}/knowledge-bases/{{id}}/faq/entries"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/faq-entries")], note="连字符改名"),
    ("DELETE", f"{V}/knowledge-bases/{{id}}/faq/entries"): dict(new=[("DELETE", f"{A}/knowledge-bases/{{id}}/faq-entries")], note="连字符改名"),
    ("GET", f"{V}/knowledge-bases/{{id}}/faq/entries/export"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/faq-entries/export")], note="连字符改名"),
    ("PUT", f"{V}/knowledge-bases/{{id}}/faq/entries/fields"): dict(new=[("PUT", f"{A}/knowledge-bases/{{id}}/faq-entries/fields")], note="连字符改名"),
    ("PUT", f"{V}/knowledge-bases/{{id}}/faq/entries/tags"): dict(new=[("PUT", f"{A}/knowledge-bases/{{id}}/faq-entries/tags")], note="连字符改名"),
    ("GET", f"{V}/knowledge-bases/{{id}}/faq/entries/{{entryId}}"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/faq-entries/{{entryId}}")], note="连字符改名"),
    ("PUT", f"{V}/knowledge-bases/{{id}}/faq/entries/{{entryId}}"): dict(new=[("PUT", f"{A}/knowledge-bases/{{id}}/faq-entries/{{entryId}}")], note="连字符改名"),
    ("POST", f"{V}/knowledge-bases/{{id}}/faq/entries/{{entryId}}/similar-questions"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/faq-entries/{{entryId}}/similar-questions")], note="连字符改名"),
    ("POST", f"{V}/knowledge-bases/{{id}}/faq/search"): dict(new=[("POST", f"{A}/knowledge-bases/{{id}}/faq-entries/search")], note="连字符改名"),
    ("POST", f"{V}/knowledge-bases/{{id}}/faq/entry"): dict(delete=True, note="删除：重复路由并入 POST faq-entries"),
    ("PUT", f"{V}/knowledge-bases/{{id}}/faq/import/last-result/display"): dict(new=[("PUT", f"{A}/knowledge-bases/{{id}}/faq-imports/last-result/display")], note="faq-imports 子资源"),
    ("GET", f"{V}/faq/import/progress/{{taskId}}"): dict(new=[("GET", f"{A}/knowledge-bases/{{id}}/faq-imports/{{taskId}}")], shape=True, note="设计决定二.4：归知识库子资源"),
    # ---- knowledge（rebuild-04，knowledge→knowledge-items）----
    ("POST", f"{V}/knowledge/folder"): dict(new=[("PUT", f"{A}/knowledge-items/folder")], note="幂等写用 PUT"),
    ("PUT", f"{V}/knowledge/image/{{id}}/{{chunkId}}"): dict(new=[("PUT", f"{A}/knowledge-items/{{id}}/chunks/{{chunkId}}/image")], note="归子资源"),
    ("PUT", f"{V}/knowledge/manual/{{id}}"): dict(new=[("PUT", f"{A}/knowledge-items/{{id}}/manual")], note="单数改名"),
    ("GET", f"{V}/knowledge/move/progress/{{taskId}}"): dict(new=[("GET", f"{A}/knowledge-items/move-tasks/{{taskId}}")], note="进度写 knowledge_task_progress"),
    # ---- chunks（rebuild-04）----
    ("GET", f"{V}/chunks/{{knowledgeId}}"): dict(new=[("GET", f"{A}/knowledge-items/{{knowledgeId}}/chunks")], note="归子资源；页码 0 起改 1 起"),
    ("DELETE", f"{V}/chunks/{{knowledgeId}}"): dict(new=[("DELETE", f"{A}/knowledge-items/{{knowledgeId}}/chunks")], note="归子资源"),
    ("PUT", f"{V}/chunks/{{knowledgeId}}/{{id}}"): dict(new=[("PUT", f"{A}/chunks/{{id}}")], note="去掉 knowledgeId，chunk ID 全局唯一"),
    ("DELETE", f"{V}/chunks/{{knowledgeId}}/{{id}}"): dict(new=[("DELETE", f"{A}/chunks/{{id}}")], note="去掉 knowledgeId"),
    ("GET", f"{V}/chunks/{{knowledgeId}}/{{id}}/revisions"): dict(new=[("GET", f"{A}/chunks/{{id}}/revisions")], note="去掉 knowledgeId"),
    ("POST", f"{V}/chunks/{{knowledgeId}}/{{id}}/revert"): dict(new=[("POST", f"{A}/chunks/{{id}}/revert")], note="去掉 knowledgeId"),
    ("GET", f"{V}/chunks/by-id/{{id}}"): dict(new=[("GET", f"{A}/chunks/{{id}}")], note="取消 by-id 旁路"),
    ("PUT", f"{V}/chunks/by-id/{{id}}/questions"): dict(new=[("PUT", f"{A}/chunks/{{id}}/questions")], note="取消 by-id 旁路"),
    ("POST", f"{V}/chunks/by-id/{{id}}/questions/regenerate"): dict(new=[("POST", f"{A}/chunks/{{id}}/questions/regenerate")], note="取消 by-id 旁路"),
    ("DELETE", f"{V}/chunks/by-id/{{id}}/questions"): dict(new=[("DELETE", f"{A}/chunks/{{id}}/questions")], note="取消 by-id 旁路"),
    # ---- chunker（rebuild-04）----
    ("POST", f"{V}/chunker/preview"): dict(new=[("POST", f"{A}/chunking/preview")], note="名词改动名词"),
    # ---- wiki（rebuild-05）----
    ("GET", f"{V}/knowledgebase/{{kbId}}/wiki/revisions/{{slug}}"): dict(new=[("GET", f"{A}/knowledge-bases/{{kbId}}/wiki/pages/{{slug}}/revisions")], note="修订并入页面子资源"),
    ("POST", f"{V}/knowledgebase/{{kbId}}/wiki/revert"): dict(new=[("POST", f"{A}/knowledge-bases/{{kbId}}/wiki/pages/{{slug}}/revert")], shape=True, note="slug 进路径，体含 version"),
    ("PUT", f"{V}/knowledgebase/{{kbId}}/wiki/folders/{{folderId}}"): dict(new=[("PUT", f"{A}/knowledge-bases/{{kbId}}/wiki/folders/{{id}}")], shape=True, note="变量改名 folderId→id（雪花字符串）"),
    ("DELETE", f"{V}/knowledgebase/{{kbId}}/wiki/folders/{{folderId}}"): dict(new=[("DELETE", f"{A}/knowledge-bases/{{kbId}}/wiki/folders/{{id}}")], shape=True, note="变量改名 folderId→id"),
    ("PUT", f"{V}/knowledgebase/{{kbId}}/wiki/move-page"): dict(new=[("PUT", f"{A}/knowledge-bases/{{kbId}}/wiki/pages/{{slug}}/move")], shape=True, note="slug 进路径，体 {folderId}"),
    ("GET", f"{V}/knowledgebase/{{kbId}}/wiki/search"): dict(new=[("GET", f"{A}/knowledge-bases/{{kbId}}/wiki/pages/search")], note="搜索并入 pages 子资源"),
    ("POST", f"{V}/knowledgebase/{{kbId}}/wiki/rebuild-links"): dict(new=[("POST", f"{A}/knowledge-bases/{{kbId}}/wiki/links/rebuild")], note="links 子资源"),
    ("POST", f"{V}/knowledgebase/{{kbId}}/wiki/auto-fix"): dict(new=[("POST", f"{A}/knowledge-bases/{{kbId}}/wiki/lint/auto-fix")], note="lint 子资源"),
    ("PUT", f"{V}/knowledgebase/{{kbId}}/wiki/issues/{{issueId}}/status"): dict(new=[("PUT", f"{A}/knowledge-bases/{{kbId}}/wiki/issues/{{id}}/status")], shape=True, note="变量改名 issueId→id"),
    # ---- datasource（rebuild-05）----
    ("POST", f"{V}/datasource"): dict(new=[("POST", f"{A}/data-sources")], note="资源名 data-sources"),
    ("GET", f"{V}/datasource"): dict(new=[("GET", f"{A}/data-sources")], note="资源名 data-sources"),
    ("GET", f"{V}/datasource/types"): dict(new=[("GET", f"{A}/data-sources/types")], note="资源名 data-sources"),
    ("GET", f"{V}/datasource/{{id}}"): dict(new=[("GET", f"{A}/data-sources/{{id}}")], note="凭据只返回 configured 布尔"),
    ("PUT", f"{V}/datasource/{{id}}"): dict(new=[("PUT", f"{A}/data-sources/{{id}}")], note="资源名 data-sources"),
    ("DELETE", f"{V}/datasource/{{id}}"): dict(new=[("DELETE", f"{A}/data-sources/{{id}}")], note="级联软删同步日志"),
    ("POST", f"{V}/datasource/{{id}}/validate"): dict(new=[("POST", f"{A}/data-sources/{{id}}/validation")], note="动作改名词子资源"),
    ("POST", f"{V}/datasource/validate-credentials"): dict(new=[("POST", f"{A}/data-sources/credential-previews")], note="动作改名词"),
    ("POST", f"{V}/datasource/{{id}}/sync"): dict(new=[("POST", f"{A}/data-sources/{{id}}/syncs")], note="动作改名词子资源"),
    ("GET", f"{V}/datasource/{{id}}/logs"): dict(new=[("GET", f"{A}/data-sources/{{id}}/sync-logs")], note="日志即同步日志"),
    ("GET", f"{V}/datasource/logs/{{logId}}"): dict(new=[("GET", f"{A}/data-sources/sync-logs/{{logId}}")], note="日志即同步日志"),
    # ---- mcp（rebuild-06）----
    ("GET", f"{V}/mcp-services/{{id}}/tool-approvals"): dict(new=[("GET", f"{A}/mcp-services/{{id}}/tool-policies")], note="tool-approvals→tool-policies（旧表 mcp_tool_approvals→mcp_tool_policies）"),
    ("PUT", f"{V}/mcp-services/{{id}}/tool-approvals/{{toolName}}"): dict(new=[("PUT", f"{A}/mcp-services/{{id}}/tools/{{toolName}}/policy")], shape=True, note="改为 /tools/{toolName}/policy；fail-open 删除"),
    # ---- mcp oauth callback（rebuild-06）----
    ("GET", f"{V}/mcp-oauth/callback"): dict(new=[("GET", f"{A}/mcp-oauth/callback")], note="admin 组专用公开回调：一次性 state+PKCE 自证，匿名放行，不与 API-Key 开放面混同"),
    # ---- agent 待审批三合一（rebuild-06）----
    ("POST", f"{V}/agent/tool-approvals/{{pendingId}}"): dict(new=[("POST", f"{A}/mcp-approvals/{{id}}/resolution")], shape=True, note="三旧接口并入 decision 枚举（APPROVE/REJECT/AUTHORIZE/CANCEL）；仅 admin，open 404"),
    ("POST", f"{V}/agent/mcp-oauth-resolutions/{{pendingId}}"): dict(new=[("POST", f"{A}/mcp-approvals/{{id}}/resolution")], shape=True, note="同上合并，OAUTH 类 decision=AUTHORIZE"),
    ("POST", f"{V}/agent/mcp-oauth-resolutions/{{pendingId}}/cancel"): dict(new=[("POST", f"{A}/mcp-approvals/{{id}}/resolution")], shape=True, note="同上合并，decision=CANCEL"),
    # ---- session / QA（rebuild-08）----
    ("POST", f"{V}/knowledge-chat/{{sessionId}}"): dict(new=[
        ("POST", f"{A}/sessions/{{id}}/knowledge-chat"),
        ("POST", f"{V}/sessions/{{id}}/knowledge-chat"),
        ("POST", f"{O}/sessions/{{id}}/knowledge-chat"),
    ], shape=True, note="admin+visitor（rebuild-08）+open（rebuild-09 MCP chat）；visitor 行按文档登记，挂件实际流量走 embed/{channelId}/chat（rebuild-07），WP8 落地时以实际消费方核对；SSE 409 同会话生成中"),
    ("POST", f"{V}/agent-chat/{{sessionId}}"): dict(new=[
        ("POST", f"{A}/sessions/{{id}}/agent-chat"),
        ("POST", f"{V}/sessions/{{id}}/agent-chat"),
        ("POST", f"{O}/sessions/{{id}}/agent-chat"),
    ], shape=True, note="admin+visitor（rebuild-08）+open（rebuild-09 MCP agent_chat）；SSE；agent 模式缺 agent 1001018005"),
    ("POST", f"{V}/knowledge-search"): dict(new=[("POST", f"{A}/sessions/{{id}}/knowledge-search")], shape=True, note="sessionId 从 body 移到路径；仅 admin"),
    ("GET", f"{V}/sessions/continue-stream/{{sessionId}}"): dict(new=[
        ("GET", f"{A}/sessions/{{id}}/stream"),
        ("GET", f"{V}/sessions/{{id}}/stream"),
    ], shape=True, note="非机械：集合动作改资源路径 GET .../stream?messageId=；admin+visitor（rebuild-08）"),
    ("DELETE", f"{V}/sessions/batch"): dict(new=[("POST", f"{A}/sessions/batch-delete")], note="非机械：DELETE 集合动作改 POST <资源>/<动词>；体 {ids} 或 {deleteAll:true}"),
    ("POST", f"{V}/sessions/{{sessionId}}/generate_title"): dict(new=[("POST", f"{A}/sessions/{{id}}/title")], shape=True, note="非机械：generate_title→title；保留虚拟线程生成"),
    # ---- messages（rebuild-08）----
    ("GET", f"{V}/messages/{{sessionId}}/load"): dict(new=[("GET", f"{A}/sessions/{{id}}/messages")], shape=True, note="消息列表并入会话资源"),
    ("DELETE", f"{V}/messages/{{sessionId}}/{{id}}"): dict(new=[("DELETE", f"{A}/sessions/{{id}}/messages/{{messageId}}")], shape=True, note="消息并入会话资源；变量改名 {id}→{messageId}"),
    ("GET", f"{V}/messages/chat-history-stats"): dict(new=[("GET", f"{A}/messages/statistics")], note="非机械：chat-history-stats→statistics"),
    # ---- channel（rebuild-07）----
    ("GET", f"{V}/im/callback/{{channelId}}"): dict(new=[("GET", f"{O}/channels/{{channelId}}/callbacks")], note="平台回调迁 open；免登录+平台验签；回包按平台原样输出"),
    ("POST", f"{V}/im/callback/{{channelId}}"): dict(new=[("POST", f"{O}/channels/{{channelId}}/callbacks")], note="平台事件回调：先验签 ACK 再异步投递；api-envelope 有意例外"),
    ("POST", f"{V}/wechat/qrcode"): dict(new=[("POST", f"{A}/wechat/qrcodes")], note="资源式路径（rebuild-07）"),
    ("POST", f"{V}/wechat/qrcode/status"): dict(new=[("GET", f"{A}/wechat/qrcodes/{{qrcode}}")], shape=True, note="状态改幂等 GET，参数从请求体改路径变量"),
    # ---- 挂件访客合并端点（rebuild-07）----
    ("POST", f"{V}/embed/{{channelId}}/knowledge-chat/{{sessionId}}"): dict(new=[("POST", f"{V}/embed/{{channelId}}/chat")], shape=True, note="与 agent-chat 合并；sessionId 移入请求体；SSE"),
    ("POST", f"{V}/embed/{{channelId}}/agent-chat/{{sessionId}}"): dict(new=[("POST", f"{V}/embed/{{channelId}}/chat")], shape=True, note="合并后 mode=AGENT，缺省 KNOWLEDGE；SSE"),
    ("POST", f"{V}/embed/{{channelId}}/sessions/{{sessionId}}/mcp-oauth-resolutions/{{pendingId}}"): dict(new=[("POST", f"{V}/embed/{{channelId}}/sessions/{{sessionId}}/mcp-approvals/{{approvalId}}/resolution")], shape=True, note="三路径合并，decision=AUTHORIZE"),
    ("POST", f"{V}/embed/{{channelId}}/sessions/{{sessionId}}/mcp-oauth-resolutions/{{pendingId}}/cancel"): dict(new=[("POST", f"{V}/embed/{{channelId}}/sessions/{{sessionId}}/mcp-approvals/{{approvalId}}/resolution")], shape=True, note="合并，decision=CANCEL"),
    ("POST", f"{V}/embed/{{channelId}}/sessions/{{sessionId}}/tool-approvals/{{pendingId}}"): dict(new=[("POST", f"{V}/embed/{{channelId}}/sessions/{{sessionId}}/mcp-approvals/{{approvalId}}/resolution")], shape=True, note="合并，decision=APPROVE/REJECT"),
}

# rebuild-09 MCP 消费清单（逐项提供 open；rebuild-09 §1.3）
MCP_OPEN: set[tuple[str, str]] = {
    ("POST", f"{V}/tenants"), ("GET", f"{V}/tenants"),
    ("POST", f"{V}/knowledge-bases"), ("GET", f"{V}/knowledge-bases"),
    ("GET", f"{V}/knowledge-bases/{{id}}"), ("DELETE", f"{V}/knowledge-bases/{{id}}"),
    ("POST", f"{V}/knowledge-bases/{{id}}/hybrid-search"),
    ("POST", f"{V}/knowledge-bases/{{id}}/knowledge/file"),
    ("POST", f"{V}/knowledge-bases/{{id}}/knowledge/url"),
    ("POST", f"{V}/knowledge-bases/{{id}}/knowledge/manual"),
    ("GET", f"{V}/knowledge-bases/{{id}}/knowledge"),
    ("PUT", f"{V}/knowledge/manual/{{id}}"),
    ("GET", f"{V}/knowledge/{{id}}"), ("DELETE", f"{V}/knowledge/{{id}}"),
    ("GET", f"{V}/chunks/{{knowledgeId}}"),
    ("DELETE", f"{V}/chunks/{{knowledgeId}}/{{id}}"),
    ("GET", f"{V}/chunks/by-id/{{id}}"),
    ("POST", f"{V}/sessions"), ("GET", f"{V}/sessions"),
    ("GET", f"{V}/sessions/{{id}}"), ("DELETE", f"{V}/sessions/{{id}}"),
    ("GET", f"{V}/knowledgebase/{{kbId}}/wiki/search"),
    ("GET", f"{V}/knowledgebase/{{kbId}}/wiki/pages/{{slug}}"),
    ("GET", f"{V}/knowledgebase/{{kbId}}/wiki/index"),
}

# rebuild 文档明确双挂的家族前缀（rebuild-06 agents/mcp-services/memory；rebuild-03 models）
DUAL_FAMILIES = (f"{V}/agents", f"{V}/mcp-services", f"{V}/memory", f"{V}/models")
DUAL_EXACT = {("GET", f"{V}/system/info")}
# agents 之下的渠道管理子资源不属于 agents 双挂家族（rebuild-07 渠道管理面，按 API-Key 保留规则走）
DUAL_EXCLUDE = (f"{V}/agents/{{id}}/im-channels", f"{V}/agents/{{id}}/embed-channels")

# rebuild 文档明确「仅 admin」的家族前缀（open 收敛，notes 记录撤销依据）
ADMIN_ONLY_FAMILIES = (
    f"{V}/skills", f"{V}/user/favorites", f"{V}/agent/",
    f"{V}/sessions", f"{V}/messages", f"{V}/steer",
    f"{V}/knowledge-bases", f"{V}/knowledge/", f"{V}/chunks", f"{V}/chunker",
    f"{V}/faq", f"{V}/knowledgebase/", f"{V}/initialization",
)


def family_in(path: str, prefixes: tuple[str, ...]) -> bool:
    return any(path == p or path.startswith(p + "/") or path.startswith(p)
               for p in prefixes)


def build() -> dict:
    ops = load_snapshot_ops()
    policies = load_apikey_policies()
    entries = []
    seen_targets: dict[tuple[str, str], list[str]] = {}

    for method, path in ops:
        domain, controller, consumers = family_of(path)
        spec = SPECIAL.get((method, path))
        targets: list[dict] = []
        notes_parts: list[str] = []
        shape_override = False
        action = "migrate"
        infra = False
        status = "pending"

        if path in ("/files", "/r/{token}", "/health"):
            infra = True
            if path == "/health":
                targets = [{"method": "GET", "path": "/health", "group": "infrastructure"}]
                status = "done"
                notes_parts.append("探针路径不动；infrastructure 例外登记")
            else:
                notes_parts.append("infrastructure 例外登记：WP3 按 rebuild-03 定目标"
                                   "（/files→访客 /api/v1/files/{handle}；/r/{token}→/api/v1/resources/{grantToken}）")
        elif spec:
            action = "delete" if spec.get("delete") else "migrate"
            shape_override = bool(spec.get("shape"))
            if spec.get("new"):
                targets = [{"method": m, "path": p,
                            "group": ("admin" if p.startswith(A)
                                      else "open" if p.startswith(O)
                                      else "visitor" if p.startswith(V)
                                      else "infrastructure")}
                           for m, p in spec["new"]]
            notes_parts.append(spec["note"])
        else:
            # 家族级机械规则
            if path.startswith(f"{V}/embed/") or path == f"{V}/embed-frame-policy/{{channelId}}":
                targets = [{"method": method, "path": path, "group": "visitor"}]
                notes_parts.append("挂件访客面不变径（rebuild-07 / 控制器实证）")
            else:
                admin_path = A + path[len(V):]
                targets = [{"method": method, "path": admin_path, "group": "admin"}]
                notes_parts.append("机械换前缀")

        # open 面构成
        admin_targets = [t for t in targets if t["group"] == "admin"]
        if not infra and admin_targets:
            reason = None
            if (method, path) in MCP_OPEN:
                reason = "rebuild-09 MCP 工具"
            elif path.startswith(DUAL_EXCLUDE):
                reason = None
                if policy_covers(policies, method, path):
                    reason = "保留既有 API-Key 能力（rebuild-07 渠道管理面，能力 manage_channels/manage）"
            elif path.startswith(DUAL_FAMILIES) or (method, path) in DUAL_EXACT:
                reason = "rebuild-06/03 明确双挂"
            elif (method, path) in SPECIAL:
                pass  # 特殊映射的 open 已在 SPECIAL 里显式给出
            elif family_in(path, ADMIN_ONLY_FAMILIES):
                if policy_covers(policies, method, path):
                    notes_parts.append("既有 API-Key 策略随迁移收敛为 admin-only"
                                       "（rebuild 文档明确仅 admin，MCP 工具清单无此项）")
            else:
                if policy_covers(policies, method, path):
                    reason = "保留既有 API-Key 能力（文档未限制）"
            if reason:
                admin = admin_targets[0]
                open_path = O + admin["path"][len(A):]
                targets.append({"method": admin["method"], "path": open_path, "group": "open"})
                notes_parts.append(f"open：{reason}")
        if not infra and not targets and action == "migrate":
            notes_parts.append("待决策")

        # 重复 target 防呆（多 legacy → 同 target 是合并语义，允许；同 entry 内重复不允许）
        for t in targets:
            key = (t["method"], t["path"])
            assert key not in {(x["method"], x["path"]) for x in targets if x is not t}

        entries.append({
            "legacy": {"method": method, "path": path},
            "targets": targets,
            "domain": domain,
            "controller": controller,
            "consumers": consumers,
            "auth": {},
            "typeRefs": [],
            "action": action,
            "status": status,
            "shapeOverride": shape_override or None,
            "infrastructure": infra or None,
            "notes": "；".join(notes_parts),
        })

    matrix = {
        "version": 1,
        "comment": "REST 三组 API 迁移台账（WP1 引导生成，见 scripts/generators/build-api-route-migration.py）。"
                   "open 面构成规则与逐条依据在每条 notes；迁移期唯一台账。",
        "entries": sorted(entries, key=lambda e: (e["legacy"]["path"], e["legacy"]["method"])),
    }
    return matrix


def main() -> int:
    matrix = build()
    entries = matrix["entries"]
    n_targets = sum(len(e["targets"]) for e in entries)
    groups: dict[str, int] = {}
    for e in entries:
        for t in e["targets"]:
            groups[t["group"]] = groups.get(t["group"], 0) + 1
    deletes = sum(1 for e in entries if e["action"] == "delete")
    MATRIX.write_text(json.dumps(matrix, ensure_ascii=False, indent=1) + "\n",
                      encoding="utf-8")
    print(f"entries={len(entries)} targets={n_targets} groups={groups} deletes={deletes}")
    print(f"written: {MATRIX}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
