import assert from 'node:assert/strict'
import { after, before, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer, type ViteDevServer } from 'vite'

let server: ViteDevServer
let relayEmbedWebhookEvent: typeof import('./index').relayEmbedWebhookEvent
let transport: { requests: Array<[string, unknown, { headers: Record<string, string> }]> }

before(async () => {
  const mocks: Record<string, string> = {
    request: `
      export const requests = [];
      export const post = (...args) => { requests.push(args); return Promise.resolve(null); };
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
      name: 'embed-webhook-relay-test',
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
  ;({ relayEmbedWebhookEvent } = await server.ssrLoadModule('/src/api/embed/index.ts'))
  transport = await server.ssrLoadModule('\0mock:request') as typeof transport
})

after(async () => {
  await server?.close()
})

test('webhook relay sends the visitor identity required by session ownership checks', () => {
  transport.requests.length = 0
  relayEmbedWebhookEvent('channel-1', 'token-1', 'session-1', 'sig-1', '  visitor-1  ', {
    type: 'message_sent',
    query: '你好',
  })

  assert.equal(transport.requests.length, 1)
  const [url, body, options] = transport.requests[0]
  assert.equal(url, '/api/v1/embed/channel-1/sessions/session-1/events')
  assert.deepEqual(body, { type: 'message_sent', sessionId: 'session-1', query: '你好', content: undefined })
  assert.deepEqual(options.headers, {
    Authorization: 'Embed token-1',
    'X-Embed-Session': 'sig-1',
    'X-Embed-Visitor': 'visitor-1',
  })
})

test('webhook relay omits an empty visitor identity instead of sending a blank header', () => {
  transport.requests.length = 0
  relayEmbedWebhookEvent('channel-1', 'token-1', 'session-1', 'sig-1', '  ', {
    type: 'message_received',
    content: '回答',
  })

  const [, , options] = transport.requests[0]
  assert.equal(Object.hasOwn(options.headers, 'X-Embed-Visitor'), false)
})
