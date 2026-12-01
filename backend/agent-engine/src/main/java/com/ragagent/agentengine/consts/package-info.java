/**
 * Agent 运行常量与无状态判定（迭代/重试上限、超时、瞬态错误识别、窗口预留）。
 *
 * <p>叶子包：只依赖 JDK 与 api，供 react/budget/tool 共享，避免兄弟包互相回引。</p>
 */
package com.ragagent.agentengine.consts;
