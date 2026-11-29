import { del, get, getDown, postUpload } from '../../utils/request.ts';
import type { components } from '@ragagent/api-client'

export type TemporaryAttachmentStatus = NonNullable<components['schemas']['TemporaryDocumentRespVo']['status']> & ('uploaded' | 'processing' | 'ready' | 'failed');

/** 键名＝服务端字段名（§14.9l S3 后为 camelCase）。 */
export type TemporaryAttachment = Omit<components['schemas']['TemporaryDocumentRespVo'], 'status' | 'imageRefs'> & {
  status: TemporaryAttachmentStatus
  imageRefs?: Array<{ originalRef?: string; url: string; mimeType?: string }>
} & Required<Pick<components['schemas']['TemporaryDocumentRespVo'], 'chunkCount' | 'expiresAt' | 'fileName' | 'fileSize' | 'fileType' | 'id' | 'sessionId' | 'tokenCount'>>

export function uploadTemporaryAttachment(
  sessionId: string,
  file: File,
  agentId?: string,
  parserEngine?: string,
  onProgress?: (percent: number) => void,
): Promise<TemporaryAttachment> {
  const form = new FormData();
  form.append('file', file);
  if (agentId) form.append('agentId', agentId);
  if (parserEngine) form.append('parserEngine', parserEngine);
  return postUpload(
    `/api/admin/v1/sessions/${sessionId}/attachments`,
    form,
    (event) => {
      if (event.total) onProgress?.(Math.round((event.loaded * 100) / event.total));
    },
  );
}

export function getTemporaryAttachment(sessionId: string, attachmentId: string): Promise<TemporaryAttachment> {
  return get(`/api/admin/v1/sessions/${sessionId}/attachments/${attachmentId}`);
}

export function previewTemporaryAttachment(sessionId: string, attachmentId: string): Promise<Blob> {
  return getDown(`/api/admin/v1/sessions/${sessionId}/attachments/${attachmentId}/preview`);
}

export function deleteTemporaryAttachment(sessionId: string, attachmentId: string): Promise<void> {
  return del(`/api/admin/v1/sessions/${sessionId}/attachments/${attachmentId}`);
}
