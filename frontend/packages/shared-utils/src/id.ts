/**
 * 对象 ID 的前端边界工具。
 *
 * 后端契约里的对象主键是 bigint，经全局 JSON 规则以十进制字符串输出
 * （JS number 只有 53 位精度）。前端因此把 ID 一律当字符串处理：
 * 存储、请求体、URL path/query、localStorage、比较都必须走字符串。
 *
 * 这里只提供最小、无副作用的转换/比较原语；不要用 Number()/parseInt()
 * 还原 ID —— 那会在 2^53 以上静默丢精度。
 */
export type Id = string

/** 把任意 ID 值收敛成十进制字符串；null/undefined 收敛成空串（非法/缺失）。 */
export const idOf = (value: unknown): Id => (value == null ? '' : String(value))

/** 精确字符串比较（两边都先按 {@link idOf} 归一，避免 number/string 抖动）。 */
export const sameId = (a: unknown, b: unknown): boolean => idOf(a) === idOf(b)

/** 非空 ID 判定：排除 null/undefined/空串，保留 "0" 这类合法十进制串。 */
export const hasId = (value: unknown): boolean => idOf(value) !== ''