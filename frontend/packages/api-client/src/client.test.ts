import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createApiClient, ApiError } from './client.ts'

/** 伪造 fetch：记录每次请求的 Request；对象体走 JSON，字符串体（SSE 帧）原样返回。 */
function fakeFetch(body: unknown, init?: { contentType?: string }) {
  const calls: Request[] = []
  const f = async (input: Request, _init?: RequestInit): Promise<Response> => {
    calls.push(input)
    const payload = typeof body === 'string' ? body : JSON.stringify(body)
    return new Response(payload, {
      status: 200,
      headers: { 'content-type': init?.contentType ?? 'application/json' },
    })
  }
  return { f: f as unknown as typeof fetch, calls }
}

const noAuth = { getToken: () => null, getLanguage: () => 'en' }

test('adds Authorization and Accept-Language headers', async () => {
  const { f, calls } = fakeFetch({ code: 0, data: [] })
  const client = createApiClient({
    baseUrl: 'http://x',
    getToken: () => 't1',
    getLanguage: () => 'zh-CN',
    fetch: f,
  })
  await client.GET('/api/v1/models')
  assert.equal(calls[0].headers.get('Authorization'), 'Bearer t1')
  assert.equal(calls[0].headers.get('Accept-Language'), 'zh-CN')
})

test('omits Authorization header when no token', async () => {
  const { f, calls } = fakeFetch({ code: 0, data: [] })
  const client = createApiClient({ baseUrl: 'http://x', ...noAuth, fetch: f })
  await client.GET('/api/v1/models')
  assert.equal(calls[0].headers.get('Authorization'), null)
})

test('unwraps data from a successful envelope', async () => {
  const { f } = fakeFetch({ code: 0, message: 'ok', data: { id: '1' } })
  const client = createApiClient({ baseUrl: 'http://x', ...noAuth, fetch: f })
  const res = await client.GET('/api/v1/models')
  // openapi-fetch 把响应体解析进 data；中间件已把 {code,message,data} 解包成 data
  assert.deepEqual(res.data, { id: '1' })
})

test('throws ApiError carrying code and message on a failed envelope', async () => {
  const { f } = fakeFetch({ code: 1004, message: 'data not exist' })
  const client = createApiClient({ baseUrl: 'http://x', ...noAuth, fetch: f })
  await assert.rejects(
    () => client.GET('/api/v1/models'),
    (err: unknown) => err instanceof ApiError && err.code === 1004 && err.msg === 'data not exist',
  )
})

test('passes through SSE responses untouched', async () => {
  const frame = 'data: {"type":"answer","content":"hi"}\n\n'
  const { f } = fakeFetch(frame, { contentType: 'text/event-stream' })
  const client = createApiClient({ baseUrl: 'http://x', ...noAuth, fetch: f })
  const res = await client.POST('/api/v1/knowledge-chat/{sessionId}', {
    params: { path: { sessionId: '1' } },
    body: { query: 'hi' } as never,
    parseAs: 'stream',
  })
  assert.equal(res.response.headers.get('content-type'), 'text/event-stream')
  assert.ok(res.data)
  assert.equal(await new Response(res.data).text(), frame)
})
