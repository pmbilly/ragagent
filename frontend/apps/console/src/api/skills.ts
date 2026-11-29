import { del, get, post, put } from '@ragagent/chat-kit/utils/request.ts'
import type { components } from '@ragagent/api-client'

/**
 * 指令型技能（**空间级**技能库；此前为平台级）。
 *
 * 技能 = 一段 SKILL.md 指令（frontmatter + 正文），运行期注入智能体提示词，
 * 模型凭指令用现有工具执行——无脚本执行面、无安装。技能**入库**
 * （skills 表），宿主目录扫描已退役。
 *
 * 可见范围 = **平台内置层**（`tenantId IS NULL`，官方预置，全员可见只读）
 * + 当前空间；写入只作用于当前空间。选择器（智能体编辑器）读
 * `GET /api/admin/v1/skills`（Viewer）；管理面 `GET/POST/PUT/DELETE /api/admin/v1/skills/catalog**`
 * 由**空间 admin** 掌控（此前是平台 SystemAdmin）。
 */
export type InstructionalSkillInfo = components['schemas']['SkillInfoResponse'] & Required<Pick<components['schemas']['SkillInfoResponse'], 'description' | 'name'>>

/** 引用该技能的智能体（删除保护的提示来源）。 */
export type SkillReference = components['schemas']['SkillReference'] & Required<Pick<components['schemas']['SkillReference'], 'agentId' | 'agentName' | 'allMode'>>

export type SkillCatalogItem = Omit<components['schemas']['SkillSummary'], 'referencedBy'> & {
  referencedBy: SkillReference[]
} & Required<Pick<components['schemas']['SkillSummary'], 'createdAt' | 'createdBy' | 'description' | 'id' | 'name' | 'slug' | 'updatedAt' | 'version'>>

export type SkillFileEntry = components['schemas']['SkillFileEntry'] & Required<Pick<components['schemas']['SkillFileEntry'], 'name' | 'path'>>

export type CreateSkillPayload = components['schemas']['CreateSkillRequest'] & Required<Pick<components['schemas']['CreateSkillRequest'], 'content' | 'description' | 'name' | 'slug'>>

/** 更新载荷：slug 不可改（服务端也不接收）。 */
export type UpdateSkillPayload = components['schemas']['UpdateSkillRequest'] & Required<Pick<components['schemas']['UpdateSkillRequest'], 'content' | 'description' | 'name'>>

/** 编辑草稿：content 是**正文**（服务端已从落库的 SKILL.md 里剥掉 frontmatter）。 */
export type SkillDetail = Omit<components['schemas']['SkillDetail'], 'referencedBy'> & {
  referencedBy: SkillReference[]
} & Required<Pick<components['schemas']['SkillDetail'], 'content' | 'createdAt' | 'createdBy' | 'description' | 'id' | 'name' | 'slug' | 'updatedAt' | 'version'>>

/** 选择器数据源：智能体编辑器 → 技能区（Viewer）。 */
export function listSkills() {
  return get<{ skills: InstructionalSkillInfo[]; skillsAvailable: boolean }>('/api/admin/v1/skills')
}

/** 技能库列表（SystemAdmin）。 */
export function listSkillCatalog() {
  return get<{ skills: SkillCatalogItem[] }>('/api/admin/v1/skills/catalog')
}

/** 新建技能（SystemAdmin）；frontmatter 由服务端组装并自校验。 */
export function createSkill(data: CreateSkillPayload) {
  return post<SkillCatalogItem>('/api/admin/v1/skills/catalog', data)
}

/** 编辑草稿（SystemAdmin）：用于「编辑」弹窗回填，正文不含 frontmatter。 */
export function getSkillCatalogItem(id: string) {
  return get<SkillDetail>(`/api/admin/v1/skills/catalog/${id}`)
}

/**
 * 更新技能（SystemAdmin）。slug 不可改；name 是运行期身份（agent 的 selectedSkills 存的是它），
 * 被引用时改名会返回 409 + 引用清单（前端应先行拦截，见 skillManagementForm.describeRenameBlock）。
 */
export function updateSkill(id: string, data: UpdateSkillPayload) {
  return put<SkillCatalogItem>(`/api/admin/v1/skills/catalog/${id}`, data)
}

/**
 * 删除技能（软删，SystemAdmin）。被智能体引用时后端返回 409 + 引用清单；
 * `force=true` 才强删（调用方必须先向用户展示影响面）。
 */
export function deleteSkill(id: string, force = false) {
  return del(`/api/admin/v1/skills/catalog/${id}${force ? '?force=true' : ''}`)
}

/** 技能文件清单（入库技能只有 SKILL.md，接口形状沿用裁剪前）。 */
export function listSkillFiles(id: string) {
  return get<{ files: SkillFileEntry[] }>(`/api/admin/v1/skills/catalog/${id}/files`)
}

/** 技能文件内容（完整 SKILL.md 原文，含 frontmatter）。 */
export function getSkillFileContent(id: string, path = 'SKILL.md') {
  return get<{ name: string; path: string; content: string }>(
    `/api/admin/v1/skills/catalog/${id}/files/content`,
    { params: { path } },
  )
}
