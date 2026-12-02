import { fileURLToPath, URL } from 'node:url'
import { resolve, dirname } from 'node:path'
import { existsSync } from 'node:fs'
import { execSync } from 'node:child_process'
import { createRequire } from 'node:module'
import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueJsx from '@vitejs/plugin-vue-jsx'

const __dirname = dirname(fileURLToPath(import.meta.url))
const require = createRequire(import.meta.url)

const pkg = require('./package.json') as { version?: string }

function resolveFrontendCommit(): string {
  const fromEnv = process.env.VITE_FRONTEND_COMMIT || process.env.GITHUB_SHA
  if (fromEnv) {
    return fromEnv.slice(0, 7)
  }
  try {
    return execSync('git rev-parse --short HEAD', { stdio: ['ignore', 'pipe', 'ignore'] })
      .toString()
      .trim()
  } catch {
    return 'unknown'
  }
}

const FRONTEND_COMMIT = resolveFrontendCommit()
// 优先用部署脚本注入的版本（= 镜像 tag）；dev / 普通构建回落到构建提交，
// 保证页面显示的是「这次实际跑的代码」，而不是写死的产品版本号。
const FRONTEND_VERSION =
  process.env.VITE_FRONTEND_VERSION ||
  (FRONTEND_COMMIT !== 'unknown' ? FRONTEND_COMMIT : pkg.version) ||
  'unknown'

// 默认后端地址 = **本仓后端端口**（HANDOFF §8：本仓 dev 用 8083，避开旧仓 8082/Go 仓 8080）。
// 2026-10-11 实测踩坑：这里原先继承 Go 仓时代的 8080，而本仓后端在 8083 ⇒ 忘设
// VITE_DEV_PROXY_TARGET 时**所有 /api 请求打到空端口**（表现为"保存成功但重新打开是空的"、
// 渠道配好后平台不回消息）—— 因为请求根本没到后端，且浏览器侧只有 XHR 失败、没有醒目提示。
const DEV_PROXY_TARGET =
  process.env.VITE_DEV_PROXY_TARGET ||
  process.env.FRONTEND_BACKEND_URL ||
  'http://localhost:8083'

function resolveVueOfficePptxEntry(): string {
  try {
    const pkgDir = dirname(require.resolve('@vue-office/pptx/package.json'))
    const candidates = [
      resolve(pkgDir, 'lib/v3/index.js'),
      resolve(pkgDir, 'lib/index.js'),
      resolve(pkgDir, 'lib/v3/vue-office-pptx.mjs'),
    ]
    const matched = candidates.find((candidate) => existsSync(candidate))
    return matched ?? '@vue-office/pptx'
  } catch {
    return '@vue-office/pptx'
  }
}


/**
 * 挂件已拆到 apps/widget（独立 dev server）。console 侧只代理 HTML 不代理模块，
 * 直接开 5173/embed/* 会拿到 console 的 SPA 而行不通——这里 302 到挂件 dev server。
 * 片段（#token=…）由浏览器保留，重定向后仍在。
 */
function embedToWidgetRedirect(): Plugin {
  const target = process.env.WIDGET_DEV_TARGET || 'http://localhost:5174'
  return {
    name: 'embed-to-widget-redirect',
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        const url = req.url ?? ''
        if (url.startsWith('/embed/') && !url.startsWith('/embed.html')) {
          res.writeHead(302, { Location: target + url })
          res.end()
          return
        }
        next()
      })
    },
  }
}

export default defineConfig({
  // 两个应用共用一份静态资源（favicon / 挂件脚本 / 骨架样式 / 离线图标精灵）
  publicDir: fileURLToPath(new URL('../../public', import.meta.url)),
  define: {
    __FRONTEND_VERSION__: JSON.stringify(FRONTEND_VERSION),
    __FRONTEND_COMMIT__: JSON.stringify(FRONTEND_COMMIT),
  },
  build: {
    // 产物仍落在 frontend/dist：部署侧（Dockerfile / nginx）在拆分期间保持不变
    outDir: resolve(__dirname, '../../dist'),
    emptyOutDir: true,
    rollupOptions: {
      input: {
        main: resolve(__dirname, 'index.html'),
      },
      output: {
        manualChunks(id) {
          // Vite 的 __vitePreload 辅助函数：谁跟它同块，谁就被所有用到动态 import 的
          // 分块静态引入。之前它落在 vendor-mermaid / vendor-highlight 里，把 1.1 MB
          // 拖进首屏；给重库命名后它又落进文档预览块（945 KB，含 xlsx）。单独成块最稳。
          if (id.includes('vite/preload-helper')) return 'vendor-preload'
          if (!id.includes('node_modules')) return
          // mermaid / highlight.js 不单独命名分块：它们只在动态 import 里用到，
          // 交给 Rollup 自然拆成异步块。此前给它们起了名字，Vite 的 __vitePreload
          // 辅助函数被塞进这两个块里，导致任何用到预加载的模块都要静态引入它们——
          // 结果是 770 KB 的 mermaid 和 351 KB 的 highlight 在首屏就下载。
          if (id.includes('marked') || id.includes('katex')) {
            return 'vendor-markdown'
          }
        },
      },
    },
  },
  plugins: [
    vue(),
    vueJsx(),
    embedToWidgetRedirect(),
  ],
  resolve: {
    alias: [
      // 只匹配裸包名：包根 barrel 会把 1400+ 个图标组件全部导出（生产 893 KB gzip），
      // 而 <t-icon name> 用的是 svg-sprite 版 Icon。换成按需 shim（见 src/shims/tdesign-icons.ts），
      // 深路径（tdesign-icons-vue-next/esm/...）不受影响。
      {
        find: /^tdesign-icons-vue-next$/,
        replacement: fileURLToPath(new URL('./src/shims/tdesign-icons.ts', import.meta.url)),
      },
      {
        find: '@',
        replacement: fileURLToPath(new URL('./src', import.meta.url)),
      },
      {
        find: '@vue-office/pptx',
        replacement: resolveVueOfficePptxEntry(),
      },
    ],
  },
  server: {
    port: 5173,
    host: true,
    // 代理配置，用于开发环境。
    // 键以 ^ 开头走正则匹配：纯前缀会把 public/ 下同前缀的静态资源也吞掉
    // （/r 曾把 /ragagent-widget.js、/ragagent-logo.webp 转发到后端吃 401）。
    proxy: {
      '^/api/': {
        target: DEV_PROXY_TARGET,
        changeOrigin: true,
        secure: false,
        // 沙箱终端等 WebSocket 升级请求也走 /api，必须开启 WS 转发，
        // 否则浏览器侧握手失败、前端表现为"一直正在连接"。
        ws: true,
      },
      '^/files/': {
        target: DEV_PROXY_TARGET,
        changeOrigin: true,
        secure: false,
      },
      // 资源句柄的 capability URL（/r/{token}）：APP_EXTERNAL_URL 指向 5173 时，
      // KB 文档页的音视频/图片直接走这里；生产由 nginx /r/ 代理。
      '^/r/': {
        target: DEV_PROXY_TARGET,
        changeOrigin: true,
        secure: false,
      },
    }
  },
  // `vite preview` 用生产构建产物(dist)本地起服务，是最接近 release 镜像的环境：
  // 同样的压缩 / 拆包 / CSS 加载顺序，可提前暴露只在生产构建出现的问题
  // （如主题变量被打包顺序覆盖）。用法：npm run build && npm run preview
  preview: {
    port: 4173,
    host: true,
    proxy: {
      '^/api/': {
        target: DEV_PROXY_TARGET,
        changeOrigin: true,
        secure: false,
        ws: true,
      },
      '^/files/': {
        target: DEV_PROXY_TARGET,
        changeOrigin: true,
        secure: false,
      },
      '^/r/': {
        target: DEV_PROXY_TARGET,
        changeOrigin: true,
        secure: false,
      }
    }
  }
})
