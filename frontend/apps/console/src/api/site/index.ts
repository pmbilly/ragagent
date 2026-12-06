import type { components } from '@ragagent/api-client'
import { get } from '@ragagent/chat-kit/utils/request.ts'

/**
 * GET /api/v1/site/branding（公共读，登录前即可取）。
 * 四项均为空串表示未配置，前端回退内置品牌资源。
 */
export type SiteBranding = components['schemas']['SiteBrandingRespVo'] & Required<
  Pick<components['schemas']['SiteBrandingRespVo'], 'title' | 'description' | 'logo' | 'icon'>
>

export function getSiteBranding(): Promise<SiteBranding> {
  return get('/api/v1/site/branding')
}
