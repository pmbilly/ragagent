import { get, getDown, post } from '../utils/request.ts'

/**
 * 知识文件的最小共享面：会话里的引用/预览只需要这三个读接口。
 *
 * <p>完整的知识库管理（增删改查、分块、生成问题…）在 console 的
 * `apps/console/src/api/knowledge-base`，不进共享包——挂件不需要它们。</p>
 */

/** 播放/下载签名 URL（详情接口不下发 filePath）。 */
export function getSignedFileUrl(kbId: string, filePath: string) {
  // rebuild-04：查询参数移进 body（POST 签名 URL）
  return post<{ url: string; expiresInSeconds: number }>(
    `/api/admin/v1/knowledge-bases/${kbId}/files/signed-url`,
    { filePath },
  )
}

/** 知识文件预览（二进制流）。 */
export function previewKnowledgeFile(id: string) {
  return getDown(`/api/admin/v1/knowledge-items/${id}/preview`)
}

/** 按 chunk_id 单独取分块（引用弹层用）。 */
export function getChunkByIdOnly(chunkId: string) {
  return get(`/api/admin/v1/chunks/${chunkId}`)
}
