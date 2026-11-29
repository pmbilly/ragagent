"""RagAgent open API 路径常量（相对 ``RAGAGENT_BASE_URL``，基址已含 ``/api/open/v1``）。

所有 MCP 客户端调用必须引用这里的常量，不得在主文件里散落字符串字面量；
``tests/test_paths_against_openapi.py`` 逐一断言 method+path 在入库 OpenAPI 的
open 组存在（文件缺失即失败，不 skip）。
"""

# 租户（open 只提供 create/list；租户详情客户端方法已删除）
TENANTS = "/tenants"

# 知识库
KNOWLEDGE_BASES = "/knowledge-bases"
KNOWLEDGE_BASE = "/knowledge-bases/{id}"
KNOWLEDGE_BASE_HYBRID_SEARCH = "/knowledge-bases/{id}/hybrid-search"

# 文档
KNOWLEDGE_FILE = "/knowledge-bases/{id}/knowledge/file"
KNOWLEDGE_URL = "/knowledge-bases/{id}/knowledge/url"
KNOWLEDGE_MANUAL = "/knowledge-bases/{id}/knowledge/manual"
KNOWLEDGE_MANUAL_BY_ID = "/knowledge/manual/{id}"
KNOWLEDGE_LIST = "/knowledge-bases/{id}/knowledge"
KNOWLEDGE_BY_ID = "/knowledge/{id}"

# 模型
MODELS = "/models"
MODEL_BY_ID = "/models/{id}"

# 会话与问答
SESSIONS = "/sessions"
SESSION_BY_ID = "/sessions/{id}"
KNOWLEDGE_CHAT = "/knowledge-chat/{sessionId}"
AGENT_CHAT = "/agent-chat/{sessionId}"

# Agent
AGENTS = "/agents"
AGENT_BY_ID = "/agents/{id}"

# 分块
CHUNKS = "/chunks/{knowledgeId}"
CHUNK_BY_ID = "/chunks/{knowledgeId}/{id}"

# Wiki（只读）
WIKI_SEARCH = "/knowledgebase/{kbId}/wiki/search"
WIKI_PAGE = "/knowledgebase/{kbId}/wiki/pages/{slug}"
WIKI_INDEX = "/knowledgebase/{kbId}/wiki/index"

#: 所有被客户端调用的 (method, path) 组合；新增调用必须同步登记。
ENDPOINTS: list[tuple[str, str]] = [
    ("POST", TENANTS),
    ("GET", TENANTS),
    ("POST", KNOWLEDGE_BASES),
    ("GET", KNOWLEDGE_BASES),
    ("GET", KNOWLEDGE_BASE),
    ("DELETE", KNOWLEDGE_BASE),
    ("POST", KNOWLEDGE_BASE_HYBRID_SEARCH),
    ("POST", KNOWLEDGE_FILE),
    ("POST", KNOWLEDGE_URL),
    ("POST", KNOWLEDGE_MANUAL),
    ("PUT", KNOWLEDGE_MANUAL_BY_ID),
    ("GET", KNOWLEDGE_LIST),
    ("GET", KNOWLEDGE_BY_ID),
    ("DELETE", KNOWLEDGE_BY_ID),
    ("POST", MODELS),
    ("GET", MODELS),
    ("GET", MODEL_BY_ID),
    ("POST", SESSIONS),
    ("GET", SESSIONS),
    ("GET", SESSION_BY_ID),
    ("DELETE", SESSION_BY_ID),
    ("POST", KNOWLEDGE_CHAT),
    ("POST", AGENT_CHAT),
    ("GET", AGENTS),
    ("GET", AGENT_BY_ID),
    ("GET", CHUNKS),
    ("DELETE", CHUNK_BY_ID),
    ("GET", WIKI_SEARCH),
    ("GET", WIKI_PAGE),
    ("GET", WIKI_INDEX),
]