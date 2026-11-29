// Chunker debug / preview API. Single endpoint that runs the adaptive
// chunker over a sample text without touching DB or embeddings. Used by
// the KB editor debug panel.

import { post } from '@ragagent/chat-kit/utils/request.ts'
import type {
  PreviewChunkingRequest,
  PreviewChunkingResponse
} from '../../types/chunker'

export function previewChunking(
  body: PreviewChunkingRequest
): Promise<PreviewChunkingResponse> {
  return post('/api/admin/v1/chunking/preview', body)
}
