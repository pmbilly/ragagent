// 生成契约类型的唯一出口：业务 API 模块只从这里引用，不再复制同形 interface。
// schema.d.ts 由 `npm run gen:api` 从 backend/app/src/test/resources/contracts/openapi-snapshot.json 生成，禁止手改。
export type { components, paths, operations } from './schema'