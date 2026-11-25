/**
 * 管理后台消息包（`i18n/locales/<lang>.ts`），供 console i18n 实例与应用侧语言审计工具消费。
 *
 * 与访客侧分属两个应用：widget 只认自己的 i18n 入口，不会把后台语言包
 * 拖进挂件首屏。
 */
import zhCN from './locales/zh-CN.ts'
import zhHK from './locales/zh-HK.ts'
import ruRU from './locales/ru-RU.ts'
import enUS from './locales/en-US.ts'
import esES from './locales/es-ES.ts'
import ptBR from './locales/pt-BR.ts'
import thTH from './locales/th-TH.ts'

export const CONSOLE_LOCALES = {
  'zh-CN': zhCN,
  'zh-HK': zhHK,
  'en-US': enUS,
  'ru-RU': ruRU,
  'es-ES': esES,
  'pt-BR': ptBR,
  'th-TH': thTH,
} as const

export type ConsoleLocaleName = keyof typeof CONSOLE_LOCALES
