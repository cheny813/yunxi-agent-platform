// 云曦营养师前端模块的配置装配唯一入口。
//
// 所有启动期配置（凭证三头 / 平台上游 / 监听端口 / 运行模式）只在本文件解析：
// bff.js、启动脚本、契约测试都从这里取值，任何地方不得再内嵌第二份默认值或凭证，
// 否则两处口径漂移会导致认证不一致（历史教训：ps1 与 sh 的 keyId 曾各写一份且互不一致）。
//
// 取值优先级（12-Factor 语义）：显式环境变量 > .env 文件 > 内置默认值。
// .env 随版本库提交（开发期凭证与上游配置），模板见 .env.example；
// 生产部署在部署环境注入环境变量覆盖，不依赖仓库内的 .env。

import { readFileSync } from 'node:fs'

/** 解析 .env 文本：支持 # 注释、空行、成对引号包裹的值；无等号的行忽略。 */
export function parseDotEnv(text) {
  const vars = {}
  for (const rawLine of String(text ?? '').split(/\r?\n/)) {
    const line = rawLine.trim()
    if (!line || line.startsWith('#')) continue
    const eq = line.indexOf('=')
    if (eq <= 0) continue
    const key = line.slice(0, eq).trim()
    let value = line.slice(eq + 1).trim()
    if (
      (value.startsWith('"') && value.endsWith('"') && value.length >= 2) ||
      (value.startsWith("'") && value.endsWith("'") && value.length >= 2)
    ) {
      value = value.slice(1, -1)
    }
    vars[key] = value
  }
  return vars
}

/** 读取 .env 文件；文件不存在返回空对象（dev 无配置可运行），其他读取错误向上抛出。 */
export function loadDotEnv(filePath) {
  try {
    return parseDotEnv(readFileSync(filePath, 'utf8'))
  } catch (error) {
    if (error?.code === 'ENOENT') return {}
    throw error
  }
}

/**
 * 解析平台身份凭证头：应用凭证三头齐备时优先；dev 模式允许回退平台用户 HTTP Basic；
 * prod 缺三头 fail-fast。输入的 env 已是「显式变量 + .env 合并」后的视图。
 */
export function resolveCredentialHeaders({ mode = 'dev', env = process.env } = {}) {
  const appId = env.YUNXI_APP_ID?.trim() || ''
  const keyId = env.YUNXI_APP_KEY_ID?.trim() || ''
  const secret = env.YUNXI_APP_SECRET?.trim() || ''
  const configured = [appId, keyId, secret].filter(Boolean).length

  if (configured === 3) {
    return {
      'X-Yunxi-App-Id': appId,
      'X-Yunxi-Key-Id': keyId,
      'X-Yunxi-Secret': secret,
    }
  }
  if (configured > 0) {
    throw new Error('应用凭证必须同时配置 YUNXI_APP_ID / YUNXI_APP_KEY_ID / YUNXI_APP_SECRET')
  }
  if (mode === 'prod') {
    throw new Error('生产模式必须配置 YUNXI_APP_ID / YUNXI_APP_KEY_ID / YUNXI_APP_SECRET')
  }

  const user = env.YUNXI_UI_USER || 'admin'
  const password = env.YUNXI_UI_PASSWORD || 'yunxi-dev-pass'
  return { Authorization: `Basic ${Buffer.from(`${user}:${password}`).toString('base64')}` }
}

/** 组装平台上游地址：显式 URL > host/port 分量 > 默认本机 40001。 */
function resolveUpstreamUrl(vars) {
  const explicit = vars.YUNXI_BACKEND_URL?.trim()
  if (explicit) return explicit
  const host = vars.BACKEND_HOST?.trim() || 'localhost'
  const port = vars.BACKEND_PORT?.trim() || '40001'
  return `http://${host}:${port}`
}

/**
 * 模块配置装配：mode 取自启动参数（--prod / --dev），其余取自「环境变量 + .env」合并视图。
 * 返回值即 BFF 启动所需的全部输入，bff.js 不再做任何第二处默认值解析。
 */
export function loadConfig({ env = process.env, argv = [], dotenvPath } = {}) {
  const fileVars = dotenvPath ? loadDotEnv(dotenvPath) : {}
  const vars = { ...fileVars, ...env }

  const mode = argv.includes('--prod') ? 'prod' : 'dev'
  const port = Number.parseInt(vars.PORT ?? '', 10) || 5173
  return {
    mode,
    port,
    upstreamUrl: resolveUpstreamUrl(vars),
    credentialHeaders: resolveCredentialHeaders({ mode, env: vars }),
  }
}
