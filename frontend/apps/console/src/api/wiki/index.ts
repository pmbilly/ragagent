import { get, post, put, del } from "@ragagent/chat-kit/utils/request.ts";
import type { components } from '@ragagent/api-client'

// encodeSlugPath encodes each segment of a hierarchical wiki slug (e.g.
// "foo/bar baz?") so the URL is safe while preserving the "/" separators
// between segments. Using encodeURIComponent on the whole slug would also
// escape the "/" and break hierarchical routing on the backend.
function encodeSlugPath(slug: string): string {
  return slug.split("/").map(encodeURIComponent).join("/");
}

// Wiki Page Types
export type WikiPage = Omit<components['schemas']['WikiPage'], 'pageMetadata'> & {
  pageMetadata: Record<string, any>
} & Required<Pick<components['schemas']['WikiPage'], 'aliases' | 'content' | 'createdAt' | 'id' | 'inLinks' | 'knowledgeBaseId' | 'outLinks' | 'pageType' | 'slug' | 'sourceRefs' | 'status' | 'summary' | 'tenantId' | 'title' | 'updatedAt' | 'version'>>

export type WikiPageListResponse = components['schemas']['WikiPageListResponse'] & Required<Pick<components['schemas']['WikiPageListResponse'], 'page' | 'pageSize' | 'pages' | 'total' | 'totalPages'>>

export type WikiFolder = components['schemas']['WikiFolder'] & Required<Pick<components['schemas']['WikiFolder'], 'createdAt' | 'depth' | 'id' | 'knowledgeBaseId' | 'name' | 'parentId' | 'path' | 'sortOrder' | 'tenantId' | 'updatedAt'>>

export type WikiFolderNode = components['schemas']['WikiFolderNode'] & Required<Pick<components['schemas']['WikiFolderNode'], 'hasChildren' | 'pageCount'>>

export type WikiFolderListResponse = Omit<components['schemas']['WikiFolderListResponse'], 'folders'> & {
  folders: WikiFolderNode[]
} & Required<Pick<components['schemas']['WikiFolderListResponse'], 'parentId'>>

export type WikiGraphMeta = components['schemas']['Meta'] & Required<Pick<components['schemas']['Meta'], 'mode' | 'returned' | 'total' | 'truncated'>>

export type WikiGraphData = Omit<components['schemas']['Data'], 'nodes' | 'edges' | 'meta'> & {
  nodes: { slug: string; title: string; pageType: string; linkCount: number; familiar?: boolean }[]
  edges: { source: string; target: string }[]
  meta: WikiGraphMeta
}

export type WikiStats = Omit<components['schemas']['WikiStats'], 'recentUpdates'> & {
  recentUpdates: WikiPage[]
} & Required<Pick<components['schemas']['WikiStats'], 'active' | 'orphanCount' | 'pagesByType' | 'pendingIssues' | 'pendingTasks' | 'totalLinks' | 'totalPages'>>

export type WikiPageIssue = components['schemas']['WikiPageIssue'] & Required<Pick<components['schemas']['WikiPageIssue'], 'createdAt' | 'description' | 'id' | 'issueType' | 'knowledgeBaseId' | 'reportedBy' | 'slug' | 'status' | 'suspectedKnowledgeIds' | 'tenantId' | 'updatedAt'>>

// Wiki API Functions
export function listWikiPages(kbId: string, params?: {
  pageType?: string;
  status?: string;
  query?: string;
  categoryPath?: string;
  categoryDepth?: number;
  page?: number;
  pageSize?: number;
  sortBy?: string;
  sortOrder?: string;
}) {
  const query = new URLSearchParams();
  if (params) {
    Object.entries(params).forEach(([key, value]) => {
      if (value !== undefined && value !== '') {
        query.set(key, String(value));
      }
    });
  }
  const qs = query.toString();
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages${qs ? '?' + qs : ''}`);
}

// listWikiFolders returns the direct child folders of parentId ("" = root),
// each enriched with a recursive pageCount and a hasChildren flag so the tree
// can render expand affordances and empty folders without a second request.
// pageTypes scopes the view to a sidebar tab: only folders whose subtree holds
// a page of those types (or are entirely empty) come back, and pageCount is
// counted within those types.
export function listWikiFolders(kbId: string, parentId = '', pageTypes = '') {
  const query = new URLSearchParams();
  if (parentId) query.set('parentId', parentId);
  if (pageTypes) query.set('pageTypes', pageTypes);
  const qs = query.toString();
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/folders${qs ? '?' + qs : ''}`);
}

// createWikiFolder creates a new empty folder under parentId ("" = root).
export function createWikiFolder(kbId: string, parentId: string, name: string) {
  return post(`/api/admin/v1/knowledgebase/${kbId}/wiki/folders`, { parentId: parentId, name });
}

// updateWikiFolder renames and/or reparents a folder. Pass moveParent: true
// (and parent_id) to reparent; omit it for a pure rename.
export function updateWikiFolder(
  kbId: string,
  folderId: string,
  data: { name?: string; parentId?: string; moveParent?: boolean },
) {
  return put(`/api/admin/v1/knowledgebase/${kbId}/wiki/folders/${folderId}`, data);
}

// deleteWikiFolder removes an empty folder (no pages, no sub-folders).
export function deleteWikiFolder(kbId: string, folderId: string) {
  return del(`/api/admin/v1/knowledgebase/${kbId}/wiki/folders/${folderId}`);
}

// moveWikiPage relocates a page into folderId ("" = root). The slug is sent in
// the body because wiki slugs are hierarchical.
export function moveWikiPage(kbId: string, slug: string, folderId: string) {
  return put(`/api/admin/v1/knowledgebase/${kbId}/wiki/move-page`, { slug, folderId: folderId });
}

export function createWikiPage(kbId: string, data: Partial<WikiPage>) {
  return post(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages`, data);
}

export function getWikiPage(kbId: string, slug: string) {
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages/${encodeSlugPath(slug)}`);
}

// WikiPageUpdatePayload is a partial update: absent fields keep their stored
// value. `version` is the optimistic-lock guard — send the version the page
// had when the user started editing; the backend answers 409 (with
// `current_version` in the body) when someone else edited in between.
export type WikiPageUpdatePayload = components['schemas']['WikiPageUpdateRequest']

export function updateWikiPage(kbId: string, slug: string, data: WikiPageUpdatePayload) {
  return put(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages/${encodeSlugPath(slug)}`, data);
}

export function deleteWikiPage(kbId: string, slug: string) {
  return del(`/api/admin/v1/knowledgebase/${kbId}/wiki/pages/${encodeSlugPath(slug)}`);
}

// WikiPageRevision is one immutable snapshot of a superseded page version.
// `content` is only populated when fetching a single revision.
export interface WikiPageRevision {
  id: string;
  tenantId: number;
  knowledgeBaseId: string;
  pageId: string;
  slug: string;
  version: number;
  title: string;
  pageType: string;
  status: string;
  content?: string;
  summary: string;
  aliases: string[];
  editSource: string;
  editorId: string;
  editedAt: string;
  createdAt: string;
}

export interface WikiRevisionListResponse {
  revisions: WikiPageRevision[];
  total: number;
  currentVersion: number;
}

// listWikiRevisions returns the page's historical snapshots newest-first
// (content omitted) plus the current version number. The current version has
// no revision row — it is the page itself.
export function listWikiRevisions(kbId: string, slug: string, params?: { limit?: number; offset?: number }) {
  const query = new URLSearchParams();
  if (params?.limit !== undefined) query.set('limit', String(params.limit));
  if (params?.offset !== undefined) query.set('offset', String(params.offset));
  const qs = query.toString();
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/revisions/${encodeSlugPath(slug)}${qs ? '?' + qs : ''}`);
}

// getWikiRevision returns one snapshot with full content.
export function getWikiRevision(kbId: string, slug: string, version: number) {
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/revisions/${encodeSlugPath(slug)}?version=${version}`);
}

// revertWikiPage rolls the page back to a stored revision. Applied as a
// regular edit: the pre-revert state is snapshotted and version advances,
// so a revert is itself revertable.
export function revertWikiPage(kbId: string, slug: string, version: number) {
  return post(`/api/admin/v1/knowledgebase/${kbId}/wiki/revert`, { slug, version });
}

export type WikiIndexEntryDTO = components['schemas']['WikiIndexEntry'] & Required<Pick<components['schemas']['WikiIndexEntry'], 'slug' | 'summary' | 'title'>>

export type WikiIndexGroup = Omit<components['schemas']['Group'], 'items'> & {
  items: WikiIndexEntryDTO[]
} & Required<Pick<components['schemas']['Group'], 'total' | 'type'>>

export type WikiIndexResponse = Omit<components['schemas']['Response'], 'groups'> & {
  groups: WikiIndexGroup[]
} & Required<Pick<components['schemas']['Response'], 'intro' | 'version'>>

// getWikiIndex fetches the structured index view for a wiki KB. The
// backend replaced the legacy "markdown blob of intro + directory" with
// { intro, groups } so a 40k-page wiki no longer round-trips multiple
// megabytes on every index open. Pass `types` to restrict which
// page_type buckets come back; `limit` bounds the per-group window;
// `cursor` resumes from a previous response.
export function getWikiIndex(
  kbId: string,
  params?: { types?: string[]; limit?: number; cursor?: string },
) {
  const query = new URLSearchParams();
  if (params) {
    if (params.types && params.types.length > 0) query.set('types', params.types.join(','));
    if (params.limit !== undefined) query.set('limit', String(params.limit));
    if (params.cursor) query.set('cursor', params.cursor);
  }
  const qs = query.toString();
  const suffix = qs ? `?${qs}` : '';
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/index${suffix}`);
}

/** 图查询参数模型（controller 手工解析 query）。 */
export type WikiGraphQueryParams = {
  mode?: 'overview' | 'ego';
  center?: string;
  depth?: number;
  types?: string[];
  limit?: number;
}

// getWikiGraph fetches a slice of the wiki link graph. Without params the
// backend returns the top-500 most-connected pages (overview mode). Pass
// `mode: 'ego', center: <slug>` to drill into a specific page's neighborhood.
// For knowledge bases with tens of thousands of pages the overview cap is
// what prevents the browser from choking on a 30MB payload / 100k SVG nodes.
export function getWikiGraph(kbId: string, params?: WikiGraphQueryParams) {
  const query = new URLSearchParams();
  if (params) {
    if (params.mode) query.set('mode', params.mode);
    if (params.center) query.set('center', params.center);
    if (params.depth !== undefined) query.set('depth', String(params.depth));
    if (params.limit !== undefined) query.set('limit', String(params.limit));
    if (params.types && params.types.length > 0) {
      query.set('types', params.types.join(','));
    }
  }
  const qs = query.toString();
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/graph${qs ? '?' + qs : ''}`);
}

export function getWikiStats(kbId: string) {
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/stats`);
}

export function searchWikiPages(kbId: string, q: string, limit?: number) {
  const params = new URLSearchParams({ q });
  if (limit) params.set('limit', String(limit));
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/search?${params.toString()}`);
}

export function listWikiIssues(kbId: string, slug?: string, status?: string) {
  const params = new URLSearchParams();
  if (slug) params.set('slug', slug);
  if (status) params.set('status', status);
  return get(`/api/admin/v1/knowledgebase/${kbId}/wiki/issues?${params.toString()}`);
}

export function updateWikiIssueStatus(kbId: string, issueId: string, status: string) {
  return put(`/api/admin/v1/knowledgebase/${kbId}/wiki/issues/${issueId}/status`, { status });
}

export function rebuildWikiLinks(kbId: string) {
  return post(`/api/admin/v1/knowledgebase/${kbId}/wiki/rebuild-links`, {});
}
