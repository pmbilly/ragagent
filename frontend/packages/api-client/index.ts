// 契约类型出口：全部来自 src/schema.d.ts 的生成结果，禁止手改或复制同形 interface。
// 运行时请求与信封解包仍归 @ragagent/request（http.ts 是唯一解包点）。
// 真正动态的协议叶子在生成类型里保持显式 unknown（OpenAPI additionalProperties）。
export type { paths, operations, components } from './src/schema'
