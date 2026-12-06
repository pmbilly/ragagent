import assert from 'node:assert/strict'
import { after, before, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer, type ViteDevServer } from 'vite'

/**
 * 宿主握手对「iframe 自己刷新」的容忍：刷新后 document.referrer 变成挂件自己的
 * 地址（dev HMR 重连 / 错误页「刷新」都会走到）。它既不是宿主，也不能拿来当
 * 信任来源，否则 bootstrap_request 会发错窗口、宿主补发的票会被全部拒收，
 * 表现为挂件一直停在骨架屏。
 */
const SELF_ORIGIN = 'http://widget.test'
const HOST_ORIGIN = 'http://host.test'

let server: ViteDevServer
let postEmbedBootstrapRequest: typeof import('./index').postEmbedBootstrapRequest
let onEmbedHostToken: typeof import('./index').onEmbedHostToken

interface PostedMessage {
  message: Record<string, unknown>
  targetOrigin: string
}

interface FakeFrame {
  posted: PostedMessage[]
  listeners: Array<(event: MessageEvent) => void>
  parent: { postMessage: (message: Record<string, unknown>, targetOrigin: string) => void }
}

function createFrame(referrer: string): FakeFrame {
  const posted: PostedMessage[] = []
  const listeners: Array<(event: MessageEvent) => void> = []
  const parent = {
    postMessage(message: Record<string, unknown>, targetOrigin: string) {
      posted.push({ message, targetOrigin })
    },
  }
  const self = {
    parent,
    location: { origin: SELF_ORIGIN, href: `${SELF_ORIGIN}/embed/channel-1` },
    addEventListener(type: string, listener: (event: MessageEvent) => void) {
      if (type === 'message') listeners.push(listener)
    },
    removeEventListener(type: string, listener: (event: MessageEvent) => void) {
      if (type !== 'message') return
      const index = listeners.indexOf(listener)
      if (index >= 0) listeners.splice(index, 1)
    },
  }
  ;(globalThis as { window?: unknown }).window = self
  ;(globalThis as { document?: unknown }).document = { referrer }
  return { posted, listeners, parent }
}

function dispatch(
  frame: FakeFrame,
  event: { source: unknown; origin: string; data: Record<string, unknown> },
) {
  for (const listener of frame.listeners.slice()) {
    listener(event as unknown as MessageEvent)
  }
}

function hostMessage(source: unknown, origin: string, token: string) {
  return {
    source,
    origin,
    data: { source: 'ragagent-host', type: 'provide_token', token, channel_id: 'channel-1' },
  }
}

before(async () => {
  const mocks: Record<string, string> = {
    request: `
      export const post = () => Promise.resolve(null);
      export const get = () => Promise.resolve(null);
      export const put = () => Promise.resolve(null);
      export const del = () => Promise.resolve(null);
    `,
    '@ragagent/shared-utils/embedBaseUrl': `export const resolveEmbedBaseUrl = () => '';`,
  }
  server = await createServer({
    configFile: false,
    root: fileURLToPath(new URL('../../..', import.meta.url)),
    plugins: [{
      name: 'embed-host-handshake-test',
      enforce: 'pre',
      resolveId(id) {
        if (id === '../../utils/request.ts') return '\0mock:request'
        if (id === '@ragagent/shared-utils/embedBaseUrl') return '\0mock:@ragagent/shared-utils/embedBaseUrl'
        return null
      },
      load(id) {
        if (id.startsWith('\0mock:')) return mocks[id.slice(6)]
        return null
      },
    }],
    optimizeDeps: { noDiscovery: true, entries: [] },
    server: { middlewareMode: true, hmr: false },
    appType: 'custom',
  })
  ;({ postEmbedBootstrapRequest, onEmbedHostToken } = await server.ssrLoadModule('/src/api/embed/index.ts'))
})

after(async () => {
  await server?.close()
})

test('iframe 自身刷新后仍能用宿主补发的票完成握手', () => {
  const frame = createFrame(`${SELF_ORIGIN}/embed/channel-1`)
  const received: Array<[string, string | undefined]> = []
  const dispose = onEmbedHostToken((token, channelId) => {
    received.push([token, channelId])
  })

  postEmbedBootstrapRequest('channel-1')
  assert.equal(frame.posted.length, 1)
  // referrer 是自己的地址：不能把 bootstrap_request 发给自己，此时只能广播
  assert.equal(frame.posted[0].targetOrigin, '*')
  assert.deepEqual(frame.posted[0].message, {
    source: 'ragagent-embed',
    type: 'bootstrap_request',
    channel_id: 'channel-1',
  })

  // 真宿主补票：来自父窗口且来源可信 -> 接收，并锁定宿主来源
  dispatch(frame, hostMessage(frame.parent, HOST_ORIGIN, 'tok-1'))
  assert.deepEqual(received, [['tok-1', 'channel-1']])

  // 非父窗口的票：忽略
  dispatch(frame, hostMessage({}, HOST_ORIGIN, 'tok-foreign'))
  // 锁定后，父窗口但异源的票：忽略
  dispatch(frame, hostMessage(frame.parent, 'http://attacker.test', 'tok-other-origin'))
  assert.deepEqual(received, [['tok-1', 'channel-1']])

  // 锁定后，父窗口同源的续期票：继续接收
  dispatch(frame, hostMessage(frame.parent, HOST_ORIGIN, 'tok-2'))
  assert.deepEqual(received, [
    ['tok-1', 'channel-1'],
    ['tok-2', 'channel-1'],
  ])

  dispose()
})
