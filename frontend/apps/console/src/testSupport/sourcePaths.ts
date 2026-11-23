import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * 源码文件的**双根**定位（测试/守卫用）。
 *
 * 应用拆分后，聊天栈位于 `packages/shared-chat/src`，其余在 `apps/console/src`。
 * 扫描类守卫关心的是"代码在不在、长什么样"，不该逐个硬编码新路径——按同一相对路径
 * 先查应用根、再查共享聊天包根即可。
 */
const HERE = dirname(fileURLToPath(import.meta.url))

export const APP_SRC = join(HERE, '..')
export const CHAT_SRC = join(HERE, '..', '..', '..', '..', 'packages', 'shared-chat', 'src')

/** 按 src 相对路径读源码：先应用根，后共享聊天包根。 */
export function readSource(rel: string): string {
  try {
    return readFileSync(join(APP_SRC, rel), 'utf8')
  } catch {
    return readFileSync(join(CHAT_SRC, rel), 'utf8')
  }
}

/** 两棵源码树的根（扫描类守卫遍历用）。 */
export function sourceRoots(): string[] {
  return [APP_SRC, CHAT_SRC]
}

/** 把某个源码文件的绝对路径还原成 src 相对路径（跨两棵根）。 */
export function srcRel(file: string): string {
  for (const root of sourceRoots()) {
    if (file.startsWith(root + '/')) return file.slice(root.length + 1)
  }
  return file
}
