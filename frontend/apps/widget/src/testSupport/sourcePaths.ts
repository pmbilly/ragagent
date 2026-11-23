import { existsSync, readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * 源码文件的**双根**定位（挂件测试用）。
 *
 * 挂件自己的源码在 `apps/widget/src`，共享聊天栈在 `packages/shared-chat/src`。
 * 扫描类守卫按同一相对路径先查挂件根、再查共享包根。
 */
const HERE = dirname(fileURLToPath(import.meta.url))

export const WIDGET_SRC = join(HERE, '..')
export const CHAT_SRC = join(HERE, '..', '..', '..', '..', 'packages', 'shared-chat', 'src')

export function sourceRoots(): string[] {
  return [WIDGET_SRC, CHAT_SRC].filter((root) => existsSync(root))
}

export function readSource(rel: string): string {
  for (const root of sourceRoots()) {
    try {
      return readFileSync(join(root, rel), 'utf8')
    } catch {
      // 继续下一个根
    }
  }
  return readFileSync(join(WIDGET_SRC, rel), 'utf8')
}
