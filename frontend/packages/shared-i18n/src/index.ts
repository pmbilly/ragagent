import { createI18n } from 'vue-i18n'
import { CONSOLE_LOCALES } from './console-locales.ts'
import { BUILT_IN_DEFAULT, resolveDefaultLocale } from './resolveDefaultLocale.ts'

// User's explicit past choice wins; otherwise use the deployment default.
// 运行时配置用局部类型断言读取：包不参与应用的 `declare global`，避免重复声明冲突。
const runtimeDefault = (window as Window & {
  __RUNTIME_CONFIG__?: { DEFAULT_LOCALE?: string }
}).__RUNTIME_CONFIG__?.DEFAULT_LOCALE

const savedLocale = localStorage.getItem('locale') || resolveDefaultLocale(
  runtimeDefault,
  import.meta.env.VITE_DEFAULT_LOCALE,
)

const i18n = createI18n({
  legacy: false,
  locale: savedLocale,
  fallbackLocale: BUILT_IN_DEFAULT,
  globalInjection: true,
  // Some translations intentionally embed `<strong>` markup (e.g. agent step summaries).
  // We render them via v-html with our own sanitization, so silence vue-i18n's HTML warning
  // to avoid flooding the console and slowing renders during history loads.
  warnHtmlMessage: false,
  messages: CONSOLE_LOCALES,
})

export default i18n
