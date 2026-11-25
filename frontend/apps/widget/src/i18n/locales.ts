/**
 * 访客侧消息包（`locales/<lang>.ts`）：一个语言一个文件，全量手写维护。
 * 键集合必须与 zh-CN 包完全一致（`embedLocale.test.ts` 守着）。
 *
 * 单独成文件：embed 入口不导入管理后台语言包。
 */
import embedZhCN from './locales/zh-CN.ts'
import embedZhHK from './locales/zh-HK.ts'
import embedRuRU from './locales/ru-RU.ts'
import embedEnUS from './locales/en-US.ts'
import embedEsES from './locales/es-ES.ts'
import embedPtBR from './locales/pt-BR.ts'
import embedThTH from './locales/th-TH.ts'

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
