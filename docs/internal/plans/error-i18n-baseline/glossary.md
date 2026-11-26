# 错误文案七语种术语表（B0 冻结）

> 用途：`backend/framework/src/main/resources/i18n/messages*.properties` 与
> `backend/app/src/main/resources/i18n/app-messages*.properties` 七语种错误文案的统一术语基准。
> 后续批次新增业务码文案必须使用本表术语；机器翻译初稿照此表校准。
> 基准来源：前端 `frontend/apps/*/src/i18n/locales/*.ts` 现行文案 + 后端现有 workspace 措辞
> （已核实：后端 1,172 个错误创建点中 0 处"租户"、40 处 workspace）。
> 硬约束：前端 `workspaceTerminology.test.ts` 禁止用户可见文案出现"租户/tenant/тенант"，
> 后端错误文案遵守同一规则——技术载体词 tenant 仅允许出现在 `{0}` 之类参数值里，不进模板。

## 1. 核心术语

| 中文 | en-US | zh-HK | es-ES | pt-BR | ru-RU | th-TH |
|---|---|---|---|---|---|---|
| 工作区 | workspace | 工作區 | espacio de trabajo | espaço de trabalho | рабочее пространство | พื้นที่ทำงาน |
| 知识库 | knowledge base | 知識庫 | base de conocimiento | base de conhecimento | база знаний | ฐานความรู้ |
| 文档 | document | 文件 | documento | documento | документ | เอกสาร |
| 分块 | chunk | 分塊 | fragmento | fragmento | фрагмент | ชิ้นส่วน |
| 会话 | session | 會話 | sesión | sessão | сессия | เซสชัน |
| 消息 | message | 訊息 | mensaje | mensagem | сообщение | ข้อความ |
| 智能体 | agent | 智能體 | agente | agente | агент | เอเจนต์ |
| 模型 | model | 模型 | modelo | modelo | модель | โมเดล |
| 记忆 | memory | 記憶 | memoria | memória | память | ความจำ |
| 收藏 | favorite | 收藏 | favorito | favorito | избранное | รายการโปรด |
| 数据源 | data source | 數據源 | fuente de datos | fonte de dados | источник данных | แหล่งข้อมูล |
| 向量库 | vector store | 向量庫 | almacén de vectores | armazenamento vetorial | векторное хранилище | คลังเวกเตอร์ |
| 联网搜索 | web search | 聯網搜索 | búsqueda web | pesquisa na web | веб-поиск | การค้นหาเว็บ |
| 渠道 | channel | 渠道 | canal | canal | канал | ช่องทาง |
| 存储 | storage | 存儲 | almacenamiento | armazenamento | хранилище | ที่เก็บข้อมูล |
| 客户 | customer | 客戶 | cliente | cliente | клиент | ลูกค้า |
| 宿主 | host | 宿主 | anfitrión | anfitrião | хост (владелец) | ผู้ให้บริการ |
| 审计 | audit | 審計 | auditoría | auditoria | аудит | การตรวจสอบ |
| 邀请 | invitation | 邀請 | invitación | convite | приглашение | คำเชิญ |
| 成员 | member | 成員 | miembro | membro | участник | สมาชิก |
| API 密钥 | API key | API 金鑰 | clave de API | chave de API | API-ключ | คีย์ API |
| 附件 | attachment | 附件 | adjunto | anexo | вложение | ไฟล์แนบ |
| 上传 | upload | 上傳 | carga | envio | загрузка | การอัปโหลด |
| 登录 | sign-in | 登入 | inicio de sesión | início de sessão | вход | การเข้าสู่ระบบ |

## 2. 高频句式

| 场景 | zh-CN 模板 | en-US 模板 |
|---|---|---|
| 资源不存在 | {0}不存在 | {0} not found |
| 已存在/重复 | {0}已存在 | {0} already exists |
| 参数不合法 | {0}不合法 | Invalid {0} |
| 不能为空 | {0}不能为空 | {0} must not be blank |
| 名称冲突 | 名称「{0}」已被使用 | The name "{0}" is already in use |
| 无权限 | 没有权限执行此操作 | You do not have permission to perform this action |
| 需要登录 | 请先登录 | Please sign in first |
| 数量超限 | {0}不能超过{1} | {0} cannot exceed {1} |
| 正在被引用 | {0}正在被{1}使用，无法{2} | {0} is in use by {1} and cannot be {2} |
| 服务暂不可用 | 服务暂时不可用，请稍后重试 | The service is temporarily unavailable. Please try again later |

## 3. 书写约定

1. `.properties` 为 UTF-8；中文/俄文/泰文直接写字符，不转 `\uXXXX`（Java 9+ properties XML/UTF-8 读取；项目统一 `Properties.load(UTF-8)` / Spring `Encoding = UTF-8`）。
2. 占位符只用 `{0}`、`{1}`…；七语种占位符集合必须一致（资源测试强制）。
3. MessageFormat 单引号语义：字面单引号写 `''`；模板中出现 `{n}` 时整串按 MessageFormat 解析，校对时必须检查撇号。
4. zh-CN 用全角标点「，。：」；en-US 用半角；文案末尾不加句号（与现行后端英文文案一致）。
5. 禁止"租户"字样进模板（见文件头硬约束）；技术值（如 tenant id）只能经参数传入。
6. 产品名、MCP、API、URL、HTTP 状态等专名不翻译；ru/th 语种中拉丁缩写保留原样。
7. 空值/敏感值不得进参数；凭据类错误只说"用户名或密码错误"，不回显原文。
