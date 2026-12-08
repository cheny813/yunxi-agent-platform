import assert from 'node:assert/strict'
import { once } from 'node:events'
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises'
import http from 'node:http'
import os from 'node:os'
import path from 'node:path'
import { test } from 'node:test'
import { createBffServer } from './bff.js'
import { resolveCredentialHeaders } from './config.js'

// 多页站托管契约：站点由若干独立 HTML 页面组成，服务端不做客户端路由兜底。
// 已知页面必须返回 200，未知路径必须返回 404，不得回退到首页内容 ——
// 回退到首页会让错误基路径被静默"首页化"，页面内相对链接再逐级叠加目录，
// 最终表现为导航点击后跳到不存在的多级路径。
const HOMEPAGE_MARKER = '免费体验'
const UNKNOWN_PATHS = [
  '/admin/',
  '/admin/pages/pages/pages/pages/recipe-make.html',
  '/pages/does-not-exist.html',
]

async function assertMpaHostingContract({ baseUrl, label, pages }) {
  for (const { path: pagePath, contains } of pages) {
    const response = await fetch(`${baseUrl}${pagePath}`, { headers: { accept: 'text/html' } })
    assert.equal(response.status, 200, `${label} ${pagePath} 应返回 200，实际 ${response.status}`)
    const body = await response.text()
    assert.ok(body.includes(contains), `${label} ${pagePath} 响应应包含「${contains}」`)
  }
  for (const unknown of UNKNOWN_PATHS) {
    const response = await fetch(`${baseUrl}${unknown}`, { headers: { accept: 'text/html' } })
    assert.equal(response.status, 404, `${label} ${unknown} 应返回 404，实际 ${response.status}`)
    const body = await response.text()
    assert.ok(!body.includes(HOMEPAGE_MARKER), `${label} ${unknown} 不应回退到首页内容`)
  }
}

async function createFixtureDist() {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'yunxi-nutritionist-dist-'))
  await mkdir(path.join(dir, 'pages'), { recursive: true })
  await writeFile(
    path.join(dir, 'index.html'),
    '<html><head><title>营养师首页</title></head><body><a href="pages/recipe-make.html">免费体验</a></body></html>',
    'utf8',
  )
  await writeFile(
    path.join(dir, 'pages', 'recipe-make.html'),
    '<html><head><title>智能配餐</title></head><body>配餐工作台</body></html>',
    'utf8',
  )
  return dir
}

async function listen(server) {
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  return server.address().port
}

async function close(server) {
  if (server?.listening) {
    server.close()
    await once(server, 'close')
  }
}

test('生产模式缺少应用凭证时拒绝启动', () => {
  assert.throws(
    () => resolveCredentialHeaders({ mode: 'prod', env: {} }),
    /YUNXI_APP_ID.*YUNXI_APP_KEY_ID.*YUNXI_APP_SECRET/,
  )
})

test('应用凭证优先于 dev Basic 回退', () => {
  const headers = resolveCredentialHeaders({
    mode: 'dev',
    env: {
      YUNXI_APP_ID: 'app-real',
      YUNXI_APP_KEY_ID: 'primary',
      YUNXI_APP_SECRET: 'secret',
      YUNXI_UI_USER: 'ignored',
      YUNXI_UI_PASSWORD: 'ignored',
    },
  })
  assert.deepEqual(headers, {
    'X-Yunxi-App-Id': 'app-real',
    'X-Yunxi-Key-Id': 'primary',
    'X-Yunxi-Secret': 'secret',
  })
})

test('dev 模式显式允许 Basic 回退', () => {
  const headers = resolveCredentialHeaders({
    mode: 'dev',
    env: { YUNXI_UI_USER: 'tester', YUNXI_UI_PASSWORD: 'pw' },
  })
  assert.equal(headers.Authorization, `Basic ${Buffer.from('tester:pw').toString('base64')}`)
})

test('BFF 注入可信凭证头并剥离浏览器伪造的认证头', async () => {
  let captured
  const upstream = http.createServer((req, res) => {
    captured = { url: req.url, headers: req.headers }
    res.writeHead(200, { 'Content-Type': 'application/json' })
    res.end('{"ok":true}')
  })
  const upstreamPort = await listen(upstream)
  const bff = createBffServer({
    mode: 'prod',
    upstreamUrl: `http://127.0.0.1:${upstreamPort}`,
    authHeaders: {
      'X-Yunxi-App-Id': 'app-real',
      'X-Yunxi-Key-Id': 'primary',
      'X-Yunxi-Secret': 'secret',
    },
  })
  const bffPort = await listen(bff)

  try {
    const response = await fetch(`http://127.0.0.1:${bffPort}/api/probe?x=1`, {
      headers: {
        Authorization: 'Basic forged',
        'X-Yunxi-App-Id': 'forged',
        'X-Yunxi-Key-Id': 'forged',
        'X-Yunxi-Secret': 'forged',
        'X-Custom': 'kept',
      },
    })
    assert.equal(response.status, 200)
    assert.deepEqual(await response.json(), { ok: true })
    assert.equal(captured.url, '/api/probe?x=1')
    assert.equal(captured.headers['x-yunxi-app-id'], 'app-real')
    assert.equal(captured.headers['x-yunxi-key-id'], 'primary')
    assert.equal(captured.headers['x-yunxi-secret'], 'secret')
    assert.equal(captured.headers.authorization, undefined)
    assert.equal(captured.headers['x-custom'], 'kept')
  } finally {
    await close(bff)
    await close(upstream)
  }
})

test('BFF 拒绝静态资源路径穿越', async () => {
  const bff = createBffServer({ mode: 'prod', distDir: process.cwd() })
  const port = await listen(bff)
  try {
    const response = await fetch(`http://127.0.0.1:${port}/%2e%2e%2fpackage.json`)
    assert.equal(response.status >= 400, true)
  } finally {
    await close(bff)
  }
})

test('prod 形态遵守多页托管契约：已知页面 200，未知路径 404', async () => {
  const distDir = await createFixtureDist()
  const bff = createBffServer({ mode: 'prod', distDir })
  const port = await listen(bff)
  try {
    await assertMpaHostingContract({
      baseUrl: `http://127.0.0.1:${port}`,
      label: 'prod',
      pages: [
        { path: '/', contains: '营养师首页' },
        { path: '/pages/recipe-make.html', contains: '智能配餐' },
      ],
    })
  } finally {
    await close(bff)
    await rm(distDir, { recursive: true, force: true })
  }
})

test('dev 形态遵守多页托管契约：已知页面 200，未知路径 404', async () => {
  const { createDevViteServer } = await import('./bff.js')
  assert.equal(
    typeof createDevViteServer,
    'function',
    'bff.js 需导出 createDevViteServer，让启动入口与测试共用同一份 dev 配置',
  )
  // 关闭 HMR 与 WebSocket：契约测试不需要热更新，且需避免与并行运行的 dev 实例争抢端口
  const vite = await createDevViteServer({ server: { hmr: false, ws: false } })
  const bff = createBffServer({ mode: 'dev', vite })
  const port = await listen(bff)
  try {
    await assertMpaHostingContract({
      baseUrl: `http://127.0.0.1:${port}`,
      label: 'dev',
      pages: [
        { path: '/', contains: '云曦营养师 · 你的 AI 营养管家' },
        { path: '/pages/recipe-make.html', contains: '智能配餐 · 云曦营养师' },
      ],
    })
  } finally {
    await close(bff)
    await vite.close()
  }
})
