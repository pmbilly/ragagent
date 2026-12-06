import type { SiteBranding } from '@/api/site/index.ts'

/** 未配置时的内置控制台标题（与 index.html 一致）。 */
export const DEFAULT_SITE_TITLE = 'RagAgent Platform'

/**
 * 把站点品牌写入文档 head：标题、meta description、favicon。
 * 任一项为空表示沿用页面内置值，不做覆盖。
 */
export function applyDocumentBranding(branding: SiteBranding, doc: Document = document): void {
  const title = branding.title?.trim() ?? ''
  if (title) {
    doc.title = title
  }

  const description = branding.description?.trim() ?? ''
  if (description) {
    let meta = doc.querySelector('meta[name="description"]')
    if (!meta) {
      meta = doc.createElement('meta')
      meta.setAttribute('name', 'description')
      doc.head.appendChild(meta)
    }
    meta.setAttribute('content', description)
  }

  const icon = branding.icon?.trim() ?? ''
  if (icon) {
    for (const rel of ['icon', 'shortcut icon', 'apple-touch-icon']) {
      let link = doc.querySelector(`link[rel="${rel}"]`)
      if (!link) {
        link = doc.createElement('link')
        link.setAttribute('rel', rel)
        doc.head.appendChild(link)
      }
      link.setAttribute('href', icon)
    }
  }
}
