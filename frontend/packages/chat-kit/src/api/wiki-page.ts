import { get } from '../utils/request.ts'

/**
 * Wiki 页面的最小共享面：会话引用里可能指向 wiki 页，渲染时需要一个读接口。
 *
 * <p>Wiki 的树/编辑/发布在 console 的 `apps/console/src/api/wiki`。</p>
 */
export interface WikiPage {
  id: string;
  tenantId: number;
  knowledgeBaseId: string;
  slug: string;
  title: string;
  pageType: string;
  status: string;
  content: string;
  summary: string;
  aliases: string[];
  parentSlug?: string;
  categoryPath?: string[];
  wikiPath?: string;
  depth?: number;
  sortOrder?: number;
  sourceRefs: string[];
  inLinks: string[];
  outLinks: string[];
  pageMetadata: Record<string, any>;
  version: number;
  // Author kind of the current version: 'pipeline' | 'agent' | 'user' |
  // 'revert'. Empty/missing on legacy rows (treat as 'pipeline').
  lastEditSource?: string;
  lastEditorId?: string;
  createdAt: string;
  updatedAt: string;
}

function encodeSlugPath(slug: string): string {
  return slug.split('/').map(encodeURIComponent).join('/')
}

export function getWikiPage(kbId: string, slug: string) {
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages/${encodeSlugPath(slug)}`)
}
