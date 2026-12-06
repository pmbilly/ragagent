import { createApp } from "vue";
import { StorageKeys } from '@ragagent/shared-utils/storageKeys'
import { createPinia } from "pinia";
import App from "./App.vue";
import router from "./router";
import "./assets/fonts.css";
import TDesign from "tdesign-vue-next";
// 引入组件库的少量全局样式变量
import "tdesign-vue-next/dist/tdesign.css";
import "@ragagent/shared-ui/theme/theme.css";
import "@/assets/dropdown-menu.less";
import "@/components/css/chat-hljs-dark.less";
// vue-virtual-scroller ships its own tiny stylesheet — required for
// RecycleScroller/DynamicScroller to size their viewport correctly.
// Without it the scroller computes 0 height and renders no items.
import "vue-virtual-scroller/dist/vue-virtual-scroller.css";
import i18n from "@/i18n";
import { setActiveI18n } from "@ragagent/shared-utils/activeI18n";
import { initTheme } from "@/composables/useTheme.ts";
import { initFont } from "@/composables/useFont.ts";
import { installTDesignIconOfflineGuard } from "@ragagent/chat-kit/utils/tdesign-icon-offline.ts";
import { installAutofillGuard } from "@/utils/disable-autofill";
import { useAuthStore } from "@/stores/auth.ts";
import { useSiteBrandingStore } from "@/stores/siteBranding.ts";
import { registerTokenRefresher } from '@ragagent/chat-kit/utils/authRefresh.ts'
import { refreshToken } from '@/api/auth/index.ts'

// 请求层的 401 刷新由 console 注入：共享包不认识登录接口，只认这个回调。
registerTokenRefresher((token) => refreshToken(token))

// 必须在 Vue 组件挂载之前执行，避免 tdesign-icons 运行时请求 tdesign.gtimg.com
installTDesignIconOfflineGuard();

initTheme();
initFont();

async function bootstrap() {
  const app = createApp(App);

  // 全局错误处理：捕获未处理的组件错误，防止白屏
  app.config.errorHandler = (err, instance, info) => {
    console.error("[RagAgent] Unhandled Vue error:", err, "\nComponent:", instance, "\nInfo:", info);
  };

  app.use(TDesign);
  const pinia = createPinia();
  app.use(pinia);

  // Capabilities (canCreateTenant, autoAcceptInvitation) are not cached
  // in localStorage — reconcile once before first paint when a session exists.
  const authStore = useAuthStore();
  if (localStorage.getItem(StorageKeys.token)) {
    try {
      await authStore.refreshFromAuthMe();
    } catch {
      // best-effort; capabilities stay at defaults until the next refresh
    }
  }

  app.use(router);
  setActiveI18n(i18n);
  app.use(i18n);

  // 品牌配置是登录前的公共读：先拿到再挂载，避免默认标题/LOGO 闪一下再替换。
  await useSiteBrandingStore().load();

  // 等首屏路由（含导航守卫、Lite 自动登录）完成后再挂载，避免先闪默认页再跳转
  await router.isReady();
  app.mount("#app");
  installAutofillGuard();
}

bootstrap();
