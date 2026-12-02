import { fileURLToPath, URL } from 'node:url'
import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'

const DEV_PROXY_TARGET =
  process.env.VITE_DEV_PROXY_TARGET ||
  process.env.FRONTEND_BACKEND_URL ||
  'http://localhost:8083'

/** Dev parity with nginx: serve embed.html for /embed/:channelId (not an SPA route). */
function embedHtmlDevFallback(): Plugin {
  return {
    name: 'embed-html-dev-fallback',
    configureServer(server) {
      server.middlewares.use((req, _res, next) => {
        const raw = req.url ?? ''
        const qIdx = raw.indexOf('?')
        const path = qIdx >= 0 ? raw.slice(0, qIdx) : raw
        const qs = qIdx >= 0 ? raw.slice(qIdx) : ''
        if (path.startsWith('/embed/') && path !== '/embed.html' && !path.includes('.')) {
          req.url = `/embed.html${qs}`
        }
        next()
      })
    },
  }
}

export default defineConfig({
  // 两个应用共用一份静态资源（favicon / 挂件脚本 / 骨架样式 / 离线图标精灵）
  publicDir: fileURLToPath(new URL('../../public', import.meta.url)),
  plugins: [vue(), embedHtmlDevFallback()],
  resolve: {
    alias: [
      {
        find: '@',
        replacement: fileURLToPath(new URL('./src', import.meta.url)),
      },
    ],
  },
  build: {
    // 挂件产物独立成目录，S7 部署时由 nginx 与服务端 console 产物并列
    outDir: fileURLToPath(new URL('../../dist-widget', import.meta.url)),
    // 与 console 的 /assets/ 分开，避免两套产物在同一 nginx 目录下撞名
    assetsDir: 'embed-assets',
    emptyOutDir: true,
    modulePreload: {
      resolveDependencies(_filename, deps, { hostId }) {
        // 挂件首屏只要引导骨架与聊天核心；重块（markdown 渲染）不进 preload
        if (hostId?.includes('embed')) {
          return deps.filter((dep) => !(
            dep.includes('vendor-markdown')
            || dep.includes('AgentStreamDisplay')
            || dep.includes('EmbedChatCore')
          ))
        }
        return deps
      },
    },
    rollupOptions: {
      input: {
        embed: fileURLToPath(new URL('./embed.html', import.meta.url)),
      },
      output: {
        manualChunks(id) {
          // 与 console 同一套分块口径：__vitePreload 辅助单独成块，markdown 重库单独命名
          if (id.includes('vite/preload-helper')) return 'vendor-preload'
          if (!id.includes('node_modules')) return
          if (id.includes('marked') || id.includes('katex')) {
            return 'vendor-markdown'
          }
        },
      },
    },
  },
  server: {
    port: 5174,
    host: true,
    proxy: {
      // 键以 ^ 开头走正则匹配：纯前缀会把 public/ 下同前缀的静态资源也吞掉
      // （/r 曾把 /ragagent-widget.js、/ragagent-logo.webp 转发到后端吃 401）。
      '^/api/': { target: DEV_PROXY_TARGET, changeOrigin: true, secure: false, ws: true },
      '^/files/': { target: DEV_PROXY_TARGET, changeOrigin: true, secure: false },
      '^/r/': { target: DEV_PROXY_TARGET, changeOrigin: true, secure: false },
    },
  },
  preview: {
    port: 4174,
    host: true,
    proxy: {
      // 键以 ^ 开头走正则匹配：纯前缀会把 public/ 下同前缀的静态资源也吞掉
      // （/r 曾把 /ragagent-widget.js、/ragagent-logo.webp 转发到后端吃 401）。
      '^/api/': { target: DEV_PROXY_TARGET, changeOrigin: true, secure: false, ws: true },
      '^/files/': { target: DEV_PROXY_TARGET, changeOrigin: true, secure: false },
      '^/r/': { target: DEV_PROXY_TARGET, changeOrigin: true, secure: false },
    },
  },
})
