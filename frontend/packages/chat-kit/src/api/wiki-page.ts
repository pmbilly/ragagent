import { get } from '../utils/request.ts'
import type { components } from '@ragagent/api-client'

/**
 * Wiki 页面的最小共享面：会话引用里可能指向 wiki 页，渲染时需要一个读接口。
 *
 * <p>Wiki 的树/编辑/发布在 console 的 `apps/console/src/api/wiki`。</p>
 */
export type WikiPage = Omit<components['schemas']['WikiPage'], 'pageMetadata'> & {
  pageMetadata: Record<string, unknown>
} & Required<Pick<components['schemas']['WikiPage'], 'aliases' | 'content' | 'createdAt' | 'id' | 'inLinks' | 'knowledgeBaseId' | 'outLinks' | 'pageType' | 'slug' | 'sourceRefs' | 'status' | 'summary' | 'tenantId' | 'title' | 'updatedAt' | 'version'>>

function encodeSlugPath(slug: string): string {
  return slug.split('/').map(encodeURIComponent).join('/')
}

export function getWikiPage(kbId: string, slug: string) {
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages/${encodeSlugPath(slug)}`)
}
