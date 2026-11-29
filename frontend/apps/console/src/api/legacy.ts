// 旧版 {success,data,message} 外壳的兼容视图。
// 后端 §2.1 已改为裸载荷；这些类型只服务尚未迁移调用点的适配函数，
// data 的**形状**必须引用 @ragagent/api-client 生成类型，不得复制。
export type LegacySuccess<T> = {
  success: boolean
  data?: T
  message?: string
}

/** 无 data 的旧回执（success + 可选 message）。 */
export type LegacyAck = {
  success: boolean
  message?: string
}

/** 扁平成功标记（不包裹 data，字段直接展开）。 */
export type LegacyFlat = {
  success: boolean
  message?: string
}