/**
 * `@ragagent/shared-ui` 出口。
 *
 * 只放 console 与 embed 两个入口共用的**纯展示**组件：数据获取、路由与业务编排
 * 留在应用侧，由调用方以 props / 事件接入。
 */
export { default as PicturePreview } from './PicturePreview.vue'
export { default as MessageTimestamp } from './MessageTimestamp.vue'
