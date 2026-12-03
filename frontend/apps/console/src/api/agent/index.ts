import { get, post, put, del } from "@ragagent/chat-kit/utils/request.ts";
import type { components } from '@ragagent/api-client'

// 智能体配置
// 智能推理下的智能体类型预设 ID
// 'rag-qa'       : 经典文档/FAQ 分块 RAG
// 'wiki-qa'      : Wiki 图谱导航问答
// 'hybrid-rag-wiki': Wiki + 分块混合检索
// 'custom'       : 完全自定义（不应用预设）
export type AgentType = 'rag-qa' | 'wiki-qa' | 'hybrid-rag-wiki' | 'data-analysis' | 'custom';

/** 智能体推荐问题配置（agent config 为动态 JsonNode）。 */
export type QuestionSuggestionConfig = {
  starters: {
    enabled: boolean;
    mode: 'curated' | 'knowledge' | 'hybrid';
    items: string[];
    count: number;
  };
  followUps: {
    enabled: boolean;
    mode: 'generated' | 'knowledge' | 'hybrid';
    count: number;
    modelId?: string;
    additionalInstruction?: string;
    categories: Array<'clarify' | 'deepen' | 'action'>;
    maxContextTurns: number;
    suppressOnFallback: boolean;
    suppressWhenAnswerAsksQuestion: boolean;
    knowledgeFallback: boolean;
    allowRegenerate: boolean;
  };
}

/** 智能体配置形状（schema 中为 JsonNode；前端表单精确视图）。 */
export type CustomAgentConfig = {
  // ===== 基础设置 =====
  agentMode?: 'quick-answer' | 'smart-reasoning';  // 运行模式：quick-answer=RAG模式, smart-reasoning=ReAct Agent模式
  // 智能推理模式下的类型预设，用于一键应用"系统提示词 + 工具 + KB 兼容性"组合
  // 仅在 agentMode === 'smart-reasoning' 时生效；quick-answer 模式忽略
  agentType?: AgentType;
  systemPrompt?: string;           // 统一系统提示词（使用 {{web_search_status}} 占位符动态控制行为）
  systemPromptId?: string;        // 引用的 prompt template ID（预设会填入此字段）
  contextTemplateId?: string;     // Inherit the referenced context template when text is empty
  contextTemplate?: string;        // 上下文模板（普通模式）

  // ===== 模型设置 =====
  modelId?: string;
  rerankModelId?: string;         // ReRank 模型 ID
  temperature?: number;
  maxCompletionTokens?: number;   // 0 = 跟随系统默认（快速问答 2048；智能推理 4096，绑沙箱可写文件时 24576）。大于 0 为自定义上限
  thinking?: boolean;                      // 是否启用思考模式（支持扩展思考的模型）
  citationEnabled?: boolean;        // 是否在最终回答中输出知识库/网页来源引用（默认开启）

  // ===== Agent模式设置 =====
  maxIterations?: number;          // 最大迭代次数；-1 表示不限制
  llmCallTimeout?: number;        // LLM调用超时时间（秒）
  allowedTools?: string[];         // 允许的工具
  // MCP服务选择模式：all=全部启用的MCP服务, selected=指定服务, none=不使用MCP
  mcpSelectionMode?: 'all' | 'selected' | 'none';
  mcpServices?: string[];          // 选择的MCP服务ID列表
  // 对话中触发 OAuth 授权时的等待超时（秒）：到点后自动跳过授权提示。
  // <=0 时使用服务端默认超时。仅对使用 OAuth 的 MCP 服务生效。
  mcpAuthWaitTimeout?: number;

  // ===== Skills设置（仅Agent模式）=====
  // Skills选择模式：all=全部预装, selected=指定, none=不使用
  skillsSelectionMode?: 'all' | 'selected' | 'none';
  selectedSkills?: string[];       // 选择的Skill名称列表

  // ===== 沙箱设置 =====

  // ===== 知识库设置 =====
  // 知识库选择模式：all=全部知识库, selected=指定知识库, none=不使用知识库
  kbSelectionMode?: 'all' | 'selected' | 'none';
  knowledgeBases?: string[];
  // 是否仅在显式 @ 提及时检索知识库（默认: false）
  // true: 只有用户通过 @ 明确提及知识库/文档时才检索
  // false: 根据 kbSelectionMode 自动检索知识库
  retrieveKbOnlyWhenMentioned?: boolean;

  // ===== 图片上传/多模态设置 =====
  imageUploadEnabled?: boolean;    // 是否启用图片上传（默认: false）
  vlmModelId?: string;            // VLM模型ID（图片分析用）
  imageStorageProvider?: string;   // 图片存储提供商
  audioUploadEnabled?: boolean;    // 是否启用音频上传/ASR转录（默认: false）
  asrModelId?: string;            // ASR模型ID（音频转录用）
  // 附件图片理解 / 扫描件 OCR 开关（默认: false，开启会增加解析耗时）
  attachmentImageUnderstanding?: boolean;
  // 扫描件 OCR 最大页数（0 = 使用全局默认 RAGAGENT_CHAT_ATTACHMENT_OCR_MAX_PAGES）
  attachmentOcrMaxPages?: number;
  // 单轮问答等待附件解析完成的最长时间（秒，0 = 使用全局默认 RAGAGENT_CHAT_ATTACHMENT_WAIT_TIMEOUT_SEC）
  attachmentParseWaitTimeoutSec?: number;

  // ===== 聊天附件解析引擎策略 =====
  // 按文件类型选择解析引擎；优先级：请求 parser_engine > 智能体规则 > 租户规则 > auto
  chatParserEngineRules?: { file_types: string[]; engine: string }[];

  // ===== 文件类型限制 =====
  // 支持的文件类型（如 ["csv", "xlsx", "xls"]）
  // 为空表示支持所有文件类型
  supportedFileTypes?: string[];

  // ===== 网络搜索设置 =====
  webSearchEnabled?: boolean;
  webSearchProviderId?: string;
  webSearchMaxResults?: number;

  // ===== 多轮对话设置 =====
  multiTurnEnabled?: boolean;     // 是否启用多轮对话
  historyTurns?: number;           // 保留历史轮数

  // ===== 长期记忆 =====
  // 该智能体是否可以读取用户的长期记忆。
  // 缺省（旧数据）等同于 true：这是一个只能"关"的开关，空间设置关闭时
  // 这里打开也不会生效。
  memoryEnabled?: boolean;

  // ===== 检索策略设置 =====
  embeddingTopK?: number;         // 向量召回TopK
  keywordThreshold?: number;       // 关键词召回阈值
  vectorThreshold?: number;        // 向量召回阈值
  rerankTopK?: number;            // 重排TopK
  rerankThreshold?: number;        // 重排阈值

  // ===== 高级设置（主要用于普通模式）=====
  enableQueryExpansion?: boolean; // 是否启用查询扩展
  enableRewrite?: boolean;         // 是否启用问题改写
  rewritePromptSystem?: string;   // 改写系统提示词
  rewritePromptUser?: string;     // 改写用户提示词模板
  fallbackStrategy?: 'fixed' | 'model'; // 兜底策略
  fallbackResponse?: string;       // 固定兜底回复
  fallbackPrompt?: string;         // 兜底提示词（模型生成时）
  // 意图提示词：非检索意图（问候、闲聊等）时覆盖主系统提示词
  intentPrompts?: Record<string, string>;

  // ===== 已废弃字段（保留兼容）=====
  questionSuggestions?: QuestionSuggestionConfig;
}

// 智能体
export type CustomAgent = Omit<components['schemas']['AgentViewRespVo'], 'config' | 'createdAt' | 'updatedAt' | 'tenantId'> & {
  config: CustomAgentConfig
  createdAt?: string
  updatedAt?: string
  // 客户端构造的内置/占位 agent（如 IM 渠道投影）没有 tenantId。
  tenantId?: string
} & Required<Pick<components['schemas']['AgentViewRespVo'], 'builtin' | 'id' | 'name'>>

// 创建智能体请求
export type CreateAgentRequest = Omit<components['schemas']['CreateAgentRequest'], 'config'> & {
  config?: CustomAgentConfig
} & Required<Pick<components['schemas']['CreateAgentRequest'], 'name'>>

// 更新智能体请求
export type UpdateAgentRequest = Omit<components['schemas']['UpdateAgentRequest'], 'config'> & {
  config?: CustomAgentConfig
} & Required<Pick<components['schemas']['UpdateAgentRequest'], 'name'>>

// 内置智能体 ID（常用的保留常量，便于代码引用）
export const BUILTIN_QUICK_ANSWER_ID = 'builtin-quick-answer';
export const BUILTIN_SMART_REASONING_ID = 'builtin-smart-reasoning';

// AgentMode 常量
export const AGENT_MODE_QUICK_ANSWER = 'quick-answer';
export const AGENT_MODE_SMART_REASONING = 'smart-reasoning';

// Deprecated: Use BUILTIN_QUICK_ANSWER_ID instead
export const BUILTIN_AGENT_NORMAL_ID = BUILTIN_QUICK_ANSWER_ID;
// Deprecated: Use BUILTIN_SMART_REASONING_ID instead
export const BUILTIN_AGENT_AGENT_ID = BUILTIN_SMART_REASONING_ID;

// 获取智能体列表（包括内置智能体）
// disabledOwnAgentIds: 当前空间在对话下拉中停用的「我的」智能体 ID，仅影响本空间
export function listAgents(params?: {
  /**
   * Optional creator filter; mirrors listKnowledgeBases. Built-in agents
   * (builtin=true) are always returned regardless of this filter so
   * the conversation dropdown never silently loses quick-answer /
   * smart-reasoning when a user picks "Created by me".
   */
  creator?: 'all' | 'mine' | 'others';
}) {
  const qs = params?.creator && params.creator !== 'all' ? `?creator=${params.creator}` : '';
  return get<{ agents: CustomAgent[]; disabledOwnAgentIds?: string[] }>(`/api/admin/v1/agents${qs}`);
}

// 获取智能体详情
export function getAgentById(id: string) {
  return get<CustomAgent>(`/api/admin/v1/agents/${id}`);
}

// 创建智能体
export function createAgent(data: CreateAgentRequest) {
  return post<CustomAgent>('/api/admin/v1/agents', data);
}

// 更新智能体
export function updateAgent(id: string, data: UpdateAgentRequest) {
  return put<CustomAgent>(`/api/admin/v1/agents/${id}`, data);
}

// 删除智能体
export function deleteAgent(id: string) {
  return del<void>(`/api/admin/v1/agents/${id}`);
}

// 复制智能体
export function copyAgent(id: string) {
  return post<CustomAgent>(`/api/admin/v1/agents/${id}/copy`);
}

// 判断是否为内置智能体（通过 agent.builtin 字段或 ID 前缀判断）
export function isBuiltinAgent(agentId: string): boolean {
  return agentId.startsWith('builtin-');
}

// 占位符定义
/** 占位符定义（动态配置视图）。 */
export type PlaceholderDefinition = {
  name: string;
  label: string;
  description: string;
}

// 占位符响应
/** 占位符响应（动态配置视图）。 */
export type PlaceholdersResponse = {
  all: PlaceholderDefinition[];
  systemPrompt: PlaceholderDefinition[];
  agentSystemPrompt: PlaceholderDefinition[];
  contextTemplate: PlaceholderDefinition[];
  rewriteSystemPrompt: PlaceholderDefinition[];
  rewritePrompt: PlaceholderDefinition[];
  fallbackPrompt: PlaceholderDefinition[];
}

// 获取占位符定义（后端统一外壳 {code,message,data} ⇒ 解包在 utils/request.ts 一处完成，
// api 层直接返回载荷；此前的 { data: resp } 手工适配已退役）
export function getPlaceholders() {
  return get<PlaceholdersResponse>('/api/admin/v1/agents/placeholders');
}

// ===== 智能体类型预设 =====

// 后端 kbFilter 结构（见 agent/management/service/AgentTypePresets）
/** 类型预设的 KB 过滤视图。 */
export type AgentTypeKBFilter = {
  anyOf?: string[];   // KB 至少拥有其一
  allOf?: string[];   // KB 必须全部拥有
  noneOf?: string[];  // KB 必须全部不拥有
}

// KB 能力标签（后端 types.KBCapabilities 的 JSON）
export type KBCapabilities = components['schemas']['Capabilities'] & Required<Pick<components['schemas']['Capabilities'], 'faq' | 'graph' | 'keyword' | 'vector' | 'wiki'>>

// 预设的"自动填充"配置载荷：仅包含被预设覆盖的字段；其他字段不动
/** 类型预设配置视图。 */
export type AgentTypePresetConfig = {
  systemPromptId?: string;
  temperature?: number;
  maxIterations?: number;
  allowedTools?: string[];
  retainRetrievalHistory?: boolean;
  faqPriorityEnabled?: boolean;
  webSearchEnabled?: boolean;
  supportedFileTypes?: string[];
  kbSelectionMode?: 'all' | 'selected' | 'none';
}

/** 类型预设文案视图。 */
export type AgentTypePresetI18n = {
  label: string;
  description: string;
}

/** 类型预设视图。 */
export type AgentTypePreset = {
  id: AgentType;
  i18n: Record<string, AgentTypePresetI18n>;
  config?: AgentTypePresetConfig;     // 为空表示"自定义"类型（无预设）
  kbFilter?: AgentTypeKBFilter;      // 为空表示所有 KB 可选
}

// 拉取类型预设列表（编辑器用）；解包同上（request.ts 一处）
export function getAgentTypePresets() {
  return get<AgentTypePreset[]>('/api/admin/v1/agents/type-presets');
}

// ===== IM渠道 =====

export type IMChannel = Omit<components['schemas']['ImChannelRowRespVo'], 'platform' | 'mode' | 'outputMode' | 'sessionMode' | 'credentials' | 'deletedAt'> & {
  platform: 'wecom' | 'feishu' | 'lark' | 'slack' | 'telegram' | 'dingtalk' | 'mattermost' | 'wechat' | 'qqbot' | 'yunzhijia'
  mode: 'webhook' | 'websocket' | 'longpoll'
  outputMode: 'stream' | 'full'
  sessionMode?: 'user' | 'thread'
  credentials: Record<string, unknown>
  deletedAt?: string | null
} & Required<Pick<components['schemas']['ImChannelRowRespVo'], 'agentId' | 'enabled' | 'id' | 'name'>>

export function listIMChannels(agentId: string) {
  return get<IMChannel[]>(`/api/admin/v1/agents/${agentId}/im-channels`);
}

// Tenant-wide overview row. Credentials are intentionally omitted — use
// listIMChannels(agentId) when you need to edit a specific channel.
export type IMChannelOverview = Omit<components['schemas']['ImChannelOverviewRespVo'], 'platform' | 'mode' | 'outputMode' | 'sessionMode'> & {
  platform: IMChannel['platform']
  mode: IMChannel['mode']
  outputMode: IMChannel['outputMode']
  sessionMode?: IMChannel['sessionMode']
} & Required<Pick<components['schemas']['ImChannelOverviewRespVo'], 'agentId' | 'agentName' | 'botIdentity' | 'createdAt' | 'enabled' | 'id' | 'name' | 'tenantId' | 'updatedAt'>>

export function listAllIMChannels() {
  return get<IMChannelOverview[]>('/api/admin/v1/im-channels');
}

export function createIMChannel(agentId: string, data: Partial<IMChannel>) {
  return post<IMChannel>(`/api/admin/v1/agents/${agentId}/im-channels`, data);
}

export function updateIMChannel(id: string, data: Partial<IMChannel>) {
  return put<IMChannel>(`/api/admin/v1/im-channels/${id}`, data);
}

export function deleteIMChannel(id: string) {
  return del<void>(`/api/admin/v1/im-channels/${id}`);
}

export function toggleIMChannel(id: string) {
  return post<IMChannel>(`/api/admin/v1/im-channels/${id}/toggle`);
}

// ===== 推荐问题 =====

// 推荐问题
export type SuggestedQuestion = Omit<components['schemas']['SuggestedQuestion'], 'source'> & {
  source: 'faq' | 'document' | 'agent_config' | 'wiki'
} & Required<Pick<components['schemas']['SuggestedQuestion'], 'question'>>

// 获取智能体推荐问题
// 根据智能体关联的知识库范围返回推荐问题，用于前端对话面板快捷提问
export function getSuggestedQuestions(
  agentId: string,
  params?: {
    knowledgeIds?: string[];
    tagScopes?: Array<{ knowledgeBaseId: string; tagIds: string[] }>;
    limit?: number;
  }
) {
  const query = new URLSearchParams();
  if (params?.knowledgeIds?.length) query.set('knowledgeIds', params.knowledgeIds.join(','));
  if (params?.tagScopes?.length) query.set('tagScopes', JSON.stringify(params.tagScopes));
  if (params?.limit) query.set('limit', String(params.limit));
  const qs = query.toString();
  return get<SuggestedQuestion[]>(`/api/admin/v1/agents/${agentId}/suggested-questions${qs ? '?' + qs : ''}`);
}
// ===== WeChat QR Code Login =====

export type WeChatQRCodeResult = components['schemas']['WechatQrcodeResponse'] & Required<Pick<components['schemas']['WechatQrcodeResponse'], 'qrcode' | 'qrcodeUrl'>>

export type WeChatQRCodeStatus = Omit<components['schemas']['WechatQrcodeStatusResponse'], 'status'> & {
  status: 'wait' | 'scaned' | 'confirmed' | 'expired'
} & Required<Pick<components['schemas']['WechatQrcodeStatusResponse'], 'baseUrl' | 'credentials'>>

export function getWeChatQRCode() {
  return post<WeChatQRCodeResult>('/api/admin/v1/wechat/qrcode');
}

export function pollWeChatQRCodeStatus(qrcode: string) {
  return post<WeChatQRCodeStatus>('/api/admin/v1/wechat/qrcode/status', { qrcode });
}
