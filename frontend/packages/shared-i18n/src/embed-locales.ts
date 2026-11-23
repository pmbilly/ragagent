/**
 * 访客侧消息包（`locales/embed/<lang>.ts`）：一个语言一个文件，全量手写维护。
 * 键集合必须与 zh-CN 包完全一致（`embedLocale.test.ts` 守着）。
 *
 * 单独成文件：embed 入口不导入管理后台语言包。
 */
import embedZhCN from './locales/embed/zh-CN.ts'
import embedZhHK from './locales/embed/zh-HK.ts'
import embedRuRU from './locales/embed/ru-RU.ts'
import embedEnUS from './locales/embed/en-US.ts'
import embedEsES from './locales/embed/es-ES.ts'
import embedPtBR from './locales/embed/pt-BR.ts'
import embedThTH from './locales/embed/th-TH.ts'

export const EMBED_LOCALES = {
  'zh-CN': embedZhCN,
  'zh-HK': embedZhHK,
  'en-US': embedEnUS,
  'ru-RU': embedRuRU,
  'es-ES': embedEsES,
  'pt-BR': embedPtBR,
  'th-TH': embedThTH,
} as const

export type EmbedLocaleName = keyof typeof EMBED_LOCALES
