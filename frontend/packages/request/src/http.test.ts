import assert from 'node:assert/strict'
import test from 'node:test'
import { createHttpClient, type HttpClientOptions } from './index.ts'

type Reply = { status?: number; data?: any }

type Harness = {
  http: ReturnType<typeof createHttpClient>
  seen: Array<{ url?: string; method?: string; headers: any }>
  counts: { refreshAccess: number; refreshEmbed: number }
}

/** 用自定义 adapter 截获真实发出的 config，并按时序返回预设响应。 */
function harness(
  overrides: Partial<HttpClientOptions> = {},
  handler?: (call: number, config: any) => Reply,
): Harness {
  const seen: Harness['seen'] = []
  const counts = { refreshAccess: 0, refreshEmbed: 0 }
  const options: HttpClientOptions = {
    baseUrl: '',
    getToken: () => null,
    getTenantId: () => null,
    getLanguage: () => 'zh-CN',
    translate: (key, params) => (params ? `${key}${JSON.stringify(params)}` : key),
    isEmbedPage: () => false,
    refreshAccessToken: async () => {
      counts.refreshAccess += 1
      return 'fresh-token'
    },
    hasEmbedTokenRefresher: () => false,
    refreshEmbedToken: async () => {
      counts.refreshEmbed += 1
      return 'ems-fresh'
    },
    newRequestId: () => 'req-id',
    maxFileSizeMb: 50,
    ...overrides,
  }

  const http = createHttpClient(options)
  http.instance.defaults.adapter = (async (config: any) => {
    const call = seen.length
    seen.push({ url: config.url, method: config.method, headers: config.headers })
    const reply = handler ? handler(call, config) : { status: 200, data: { code: 0, message: 'ok', data: { id: 1 } } }
    const status = reply.status ?? 200
    const response: any = { status, statusText: '', headers: {}, config, data: reply.data }
    if (status >= 200 && status < 300) return response
    throw Object.assign(new Error(`Request failed with status code ${status}`), {
      config,
      response,
      isAxiosError: true,
    })
  }) as any

  return { http, seen, counts }
}

function headerOf(config: { headers: any }, name: string): string | undefined {
  return config.headers?.[name]
}

test('无 token 时不附 Authorization，但恒附 Accept-Language 与 X-Request-ID', async () => {
  const { http, seen } = harness()
  await http.get('/api/v1/anything')

  assert.equal(headerOf(seen[0], 'Authorization'), undefined)
  assert.equal(headerOf(seen[0], 'Accept-Language'), 'zh-CN')
  assert.equal(headerOf(seen[0], 'X-Request-ID'), 'req-id')
})

test('有 token 时注入 Bearer', async () => {
  const { http, seen } = harness({ getToken: () => 'jwt-1' })
  await http.get('/api/v1/anything')

  assert.equal(headerOf(seen[0], 'Authorization'), 'Bearer jwt-1')
})

test('已带 Embed 前缀的 Authorization 不被本地 JWT 覆盖', async () => {
  const { http, seen } = harness({ getToken: () => 'jwt-1' })
  await http.get('/api/v1/embed/c1/chat', { headers: { Authorization: 'Embed ems-old' } })

  assert.equal(headerOf(seen[0], 'Authorization'), 'Embed ems-old')
})

test('X-Tenant-ID 只在登录态请求上附：embed 认证与 embed 路径都跳过', async () => {
  const withTenant = harness({ getTenantId: () => '42' })
  await withTenant.http.get('/api/v1/sessions')
  assert.equal(headerOf(withTenant.seen[0], 'X-Tenant-ID'), '42')

  const embedAuth = harness({ getTenantId: () => '42' })
  await embedAuth.http.get('/api/v1/sessions', { headers: { Authorization: 'Embed ems-1' } })
  assert.equal(headerOf(embedAuth.seen[0], 'X-Tenant-ID'), undefined)

  const embedPath = harness({ getTenantId: () => '42' })
  await embedPath.http.get('/api/v1/embed/c1/chat')
  assert.equal(headerOf(embedPath.seen[0], 'X-Tenant-ID'), undefined)
})

test('每次请求重生成 X-Request-ID', async () => {
  let n = 0
  const { http, seen } = harness({ newRequestId: () => `req-${++n}` })
  await http.get('/api/v1/a')
  await http.get('/api/v1/b')

  assert.equal(seen[0].headers['X-Request-ID'], 'req-2')
  assert.equal(seen[1].headers['X-Request-ID'], 'req-3')
})

test('成功信封解包成 data，$httpStatus 非枚举且带状态码', async () => {
  const { http } = harness()
  const result: any = await http.get('/api/v1/anything')

  assert.deepEqual({ ...result }, { id: 1 })
  assert.equal(result.$httpStatus, 200)
  assert.equal(Object.keys(result).includes('$httpStatus'), false)
  assert.equal(JSON.stringify(result).includes('$httpStatus'), false)
})

test('非信封对象原样返回并挂状态码', async () => {
  const { http } = harness({}, () => ({ status: 200, data: { items: [1, 2] } }))
  const result: any = await http.get('/api/v1/anything')

  assert.deepEqual({ ...result }, { items: [1, 2] })
  assert.equal(result.$httpStatus, 200)
})

test('2xx 但 code!==0 按失败拒绝，带 code 与状态码', async () => {
  const { http } = harness({}, () => ({ status: 200, data: { code: 5, message: 'bad', data: { detail: 'x' } } }))

  await assert.rejects(http.get('/api/v1/anything'), (err: any) => {
    assert.equal(err.code, 5)
    assert.equal(err.message, 'bad')
    assert.equal(err.data.detail, 'x')
    assert.equal(err.$httpStatus, 200)
    return true
  })
})

test('公开接口的 401 与 403 直接抛出，不触发刷新', async () => {
  const { http, counts } = harness({}, () => ({ status: 401, data: { message: '链接已过期' } }))

  await assert.rejects(http.get('/auth/login'), (err: any) => {
    assert.equal(err.message, '链接已过期')
    assert.equal(err.$httpStatus, 401)
    return true
  })
  assert.equal(counts.refreshAccess, 0)
})

test('嵌入会话票 401：换票后带新票重放一次，刷新不参与', async () => {
  const { http, seen, counts } = harness(
    { hasEmbedTokenRefresher: () => true },
    (call) => (call === 0
      ? { status: 401, data: { message: 'expired' } }
      : { status: 200, data: { code: 0, message: 'ok', data: { ok: true } } }),
  )

  const result: any = await http.get('/api/v1/embed/c1/chat', { headers: { Authorization: 'Embed ems-old' } })

  assert.deepEqual({ ...result }, { ok: true })
  assert.equal(headerOf(seen[1], 'Authorization'), 'Embed ems-fresh')
  assert.equal(counts.refreshEmbed, 1)
  assert.equal(counts.refreshAccess, 0)
})

test('换票后仍 401 不再重放（只重试一次）', async () => {
  const { http, counts } = harness(
    { hasEmbedTokenRefresher: () => true },
    () => ({ status: 401, data: { message: 'expired' } }),
  )

  await assert.rejects(http.get('/api/v1/embed/c1/chat', { headers: { Authorization: 'Embed ems-old' } }))
  assert.equal(counts.refreshEmbed, 1)
  assert.equal(counts.refreshAccess, 0)
})

test('登录态 401 走单飞刷新并带新 Bearer 重放，刷新文案被翻译后传入', async () => {
  let seenMessages: any = null
  // 刷新实现会把新 token 写回存储，重放时请求拦截器读到的是新值
  let stored = 'jwt-old'
  const { http, seen } = harness(
    {
      getToken: () => stored,
      refreshAccessToken: async (messages) => {
        seenMessages = messages
        stored = 'jwt-new'
        return stored
      },
    },
    (call) => (call === 0
      ? { status: 401, data: { message: 'unauthorized' } }
      : { status: 200, data: { code: 0, message: 'ok', data: { ok: true } } }),
  )

  const result: any = await http.get('/api/v1/sessions')

  assert.deepEqual({ ...result }, { ok: true })
  assert.equal(headerOf(seen[1], 'Authorization'), 'Bearer jwt-new')
  assert.deepEqual(seenMessages, {
    pleaseRelogin: 'error.pleaseRelogin',
    tokenRefreshFailed: 'error.tokenRefreshFailed',
  })
})

test('嵌入页的 401 直接拒绝，不走刷新', async () => {
  const { http, counts } = harness({ isEmbedPage: () => true }, () => ({ status: 401, data: { message: 'no ticket' } }))

  await assert.rejects(http.get('/api/v1/sessions'), (err: any) => {
    assert.equal(err.message, 'no ticket')
    return true
  })
  assert.equal(counts.refreshAccess, 0)
})

test('413 归一为文件过大文案（带 size 参数），并标记 success=false', async () => {
  const { http } = harness({ maxFileSizeMb: 50 }, () => ({ status: 413, data: '' }))

  await assert.rejects(http.post('/api/v1/upload'), (err: any) => {
    assert.equal(err.status, 413)
    assert.equal(err.success, false)
    assert.equal(err.message, 'error.fileSizeExceeded{"size":50}')
    return true
  })
})

test('无响应（网络错误）归一为 networkError 文案', async () => {
  const { http } = harness()
  http.instance.defaults.adapter = (async () => {
    throw new Error('socket hang up')
  }) as any

  await assert.rejects(http.get('/api/v1/anything'), (err: any) => {
    assert.equal(err.message, 'error.networkError')
    return true
  })
})

test('错误体 message 提取优先级：error.message → message → 原始字符串，并摊平其余字段', async () => {
  const nested = harness({}, () => ({ status: 400, data: { error: { code: 'E1', message: 'boom' } } }))
  await assert.rejects(nested.http.get('/api/v1/a'), (err: any) => {
    assert.equal(err.message, 'boom')
    assert.equal(err.error.code, 'E1')
    assert.equal(err.$httpStatus, 400)
    return true
  })

  const plain = harness({}, () => ({ status: 400, data: 'plain failure' }))
  await assert.rejects(plain.http.get('/api/v1/a'), (err: any) => {
    assert.equal(err.message, 'plain failure')
    return true
  })
})

test('SSE 请求用事件流 Content-Type，响应体不挂状态码', async () => {
  const { http, seen } = harness({}, () => ({ status: 200, data: 'data: ping\n\n' }))
  const body = await http.postChat<string>('/api/v1/chat/s1', {})

  assert.equal(headerOf(seen[0], 'Content-Type'), 'text/event-stream;charset=utf-8')
  assert.equal(body, 'data: ping\n\n')
  assert.equal((body as any).$httpStatus, undefined)
})

test('unwrapEnvelope 只吃精确三键外壳，不误伤业务字段 data', () => {
  const { http } = harness()

  assert.deepEqual(http.unwrapEnvelope({ code: 0, message: 'ok', data: { id: 1 } }), { id: 1 })
  assert.deepEqual(http.unwrapEnvelope({ data: { id: 1 } }), { data: { id: 1 } })
  assert.deepEqual(http.unwrapEnvelope({ code: 0, data: { id: 1 }, extra: true }), { code: 0, data: { id: 1 }, extra: true })
})
