import { createReadStream } from 'node:fs'
import { stat } from 'node:fs/promises'
import http from 'node:http'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { loadConfig } from './config.js'

const moduleRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const PROXY_PREFIXES = ['/api', '/v1', '/js']
const HOP_BY_HOP_HEADERS = new Set([
  'connection', 'proxy-connection', 'keep-alive', 'transfer-encoding', 'upgrade',
  'te', 'trailer', 'host',
])
const BROWSER_AUTH_HEADERS = new Set([
  'authorization', 'cookie', 'x-yunxi-app-id', 'x-yunxi-key-id', 'x-yunxi-secret',
])
const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.woff2': 'font/woff2',
  '.ico': 'image/x-icon',
}

function isProxyPath(pathname) {
  return PROXY_PREFIXES.some(prefix => pathname === prefix || pathname.startsWith(`${prefix}/`))
}

function buildUpstreamHeaders(req, authHeaders) {
  const headers = {}
  for (const [name, value] of Object.entries(req.headers)) {
    const lower = name.toLowerCase()
    if (value === undefined || HOP_BY_HOP_HEADERS.has(lower) || BROWSER_AUTH_HEADERS.has(lower)) continue
    headers[name] = value
  }
  return { ...headers, ...authHeaders }
}

function proxyRequest(req, res, upstreamUrl, authHeaders) {
  let target
  try {
    target = new URL(req.url || '/', upstreamUrl)
  } catch {
    res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' })
    res.end('{"error":"invalid upstream url"}')
    return
  }

  const upstreamReq = http.request(target, {
    method: req.method,
    headers: buildUpstreamHeaders(req, authHeaders),
    timeout: 120_000,
  }, upstreamRes => {
    const headers = {}
    for (const [name, value] of Object.entries(upstreamRes.headers)) {
      if (value === undefined || HOP_BY_HOP_HEADERS.has(name.toLowerCase())) continue
      headers[name] = value
    }
    if (headers['content-type']?.includes('text/event-stream')) {
      headers['cache-control'] = 'no-cache, no-transform'
      headers['connection'] = 'keep-alive'
      headers['x-accel-buffering'] = 'no'
    }
    res.writeHead(upstreamRes.statusCode || 502, headers)
    upstreamRes.pipe(res)
  })

  upstreamReq.on('timeout', () => upstreamReq.destroy(new Error('upstream timeout')))
  upstreamReq.on('error', error => {
    if (res.headersSent) {
      res.destroy(error)
      return
    }
    res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' })
    res.end(JSON.stringify({ error: 'upstream unavailable', detail: error.message }))
  })
  req.on('aborted', () => upstreamReq.destroy())
  req.pipe(upstreamReq)
}

async function respondNotFound(res, root) {
  let built = true
  try {
    await stat(root)
  } catch {
    built = false
  }
  res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' })
  res.end(built ? '404 Not Found' : '请先执行 npm run build')
}

// 静态托管多页站：仅分发真实存在的文件，未知路径返回 404。
// 不做"未知路径回退首页"，否则错误的基路径会被静默首页化，
// 页面内的相对链接再按当前路径逐级叠加目录，表现为导航跳转到多级错误路径。
async function serveStatic(req, res, distDir) {
  let pathname
  try {
    pathname = decodeURIComponent(new URL(req.url || '/', 'http://localhost').pathname)
  } catch {
    res.writeHead(400).end()
    return
  }
  if (pathname.includes('\0') || pathname.includes('\\') || pathname.split('/').includes('..')) {
    res.writeHead(403).end()
    return
  }

  const root = path.resolve(distDir)
  let filePath = path.resolve(root, `.${pathname}`)
  if (filePath !== root && !filePath.startsWith(`${root}${path.sep}`)) {
    res.writeHead(403).end()
    return
  }

  try {
    const info = await stat(filePath)
    if (info.isDirectory()) filePath = path.join(filePath, 'index.html')
  } catch {
    await respondNotFound(res, root)
    return
  }

  try {
    const info = await stat(filePath)
    if (!info.isFile()) throw new Error('not a file')
  } catch {
    await respondNotFound(res, root)
    return
  }

  res.writeHead(200, {
    'Content-Type': MIME_TYPES[path.extname(filePath).toLowerCase()] || 'application/octet-stream',
  })
  createReadStream(filePath).pipe(res)
}

export function createBffServer({
  mode = 'dev',
  distDir = path.join(moduleRoot, 'dist'),
  upstreamUrl = 'http://localhost:40001',
  authHeaders = {},
  vite,
} = {}) {
  return http.createServer((req, res) => {
    const pathname = new URL(req.url || '/', 'http://localhost').pathname
    if (isProxyPath(pathname)) {
      proxyRequest(req, res, upstreamUrl, authHeaders)
      return
    }
    if (mode === 'dev' && vite) {
      vite.middlewares(req, res, () => { void serveStatic(req, res, distDir) })
      return
    }
    void serveStatic(req, res, distDir)
  })
}

// dev 形态的 Vite 实例工厂：启动入口与契约测试共用同一份配置，避免两处配置漂移。
// appType 必须是 'mpa'（多页应用）：站点由若干独立 HTML 页面组成，没有客户端路由。
// 若用 'spa'，Vite 会把任意未知路径重写为 /index.html 返回，让错误路径被首页化。
// server 覆盖参数供不需要热更新的调用方（如契约测试）关闭 HMR 与 WebSocket 端口占用。
export async function createDevViteServer({ server: serverOverrides = {} } = {}) {
  const { createServer } = await import('vite')
  return createServer({
    root: moduleRoot,
    server: { middlewareMode: true, ...serverOverrides },
    appType: 'mpa',
  })
}

export async function start(argv = process.argv.slice(2)) {
  // 配置装配唯一入口在 server/config.js：mode 取自 argv，其余取自「环境变量 + 模块根 .env」。
  const config = loadConfig({ argv, dotenvPath: path.join(moduleRoot, '.env') })
  const { mode, port, upstreamUrl } = config
  const authHeaders = config.credentialHeaders
  let vite

  if (mode === 'dev') {
    vite = await createDevViteServer()
  }

  const server = createBffServer({ mode, upstreamUrl, authHeaders, vite })
  server.listen(port, () => {
    console.log(`[bff] ${mode} 模式，监听 http://localhost:${port}`)
    console.log(`[bff] 上游平台：${upstreamUrl}`)
    console.log(`[bff] 平台身份：${authHeaders['X-Yunxi-App-Id'] ? `app ${authHeaders['X-Yunxi-App-Id']}` : 'dev Basic 回退'}`)
  })

  const shutdown = async () => {
    server.close()
    if (vite) await vite.close()
    process.exit(0)
  }
  process.on('SIGTERM', () => { void shutdown() })
  process.on('SIGINT', () => { void shutdown() })
  return server
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  start().catch(error => {
    console.error(`[bff] 启动失败：${error.message}`)
    process.exit(1)
  })
}
