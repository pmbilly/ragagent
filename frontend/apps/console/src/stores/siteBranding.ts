import { defineStore } from 'pinia'
import { getSiteBranding } from '@/api/site/index.ts'
import { applyDocumentBranding } from '@/utils/siteBranding'

/**
 * 站点品牌（标题/描述/LOGO/图标）。登录页与侧栏在认证前就要展示，
 * 因此数据来自公共读接口，失败时保持内置资源、不阻断启动。
 */
export const useSiteBrandingStore = defineStore('siteBranding', {
  state: () => ({
    loaded: false,
    title: '',
    description: '',
    logo: '',
    icon: '',
  }),
  getters: {
    displayTitle: (state): string => state.title.trim(),
    logoUrl: (state): string => state.logo.trim(),
  },
  actions: {
    async load() {
      try {
        const branding = await getSiteBranding()
        this.title = branding.title ?? ''
        this.description = branding.description ?? ''
        this.logo = branding.logo ?? ''
        this.icon = branding.icon ?? ''
        applyDocumentBranding(branding)
      } catch {
        // 品牌是增强项：接口失败时继续用内置标题/LOGO，不影响登录与导航。
      } finally {
        this.loaded = true
      }
    },
  },
})
