// 旧版 {success,data,message} 外壳：仅服务尚未迁移的调用点；data 形状引用 @ragagent/api-client 生成类型。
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