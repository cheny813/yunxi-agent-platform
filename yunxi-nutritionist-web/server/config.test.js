import assert from 'node:assert/strict'
import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { after, test } from 'node:test'
import { loadConfig, loadDotEnv, parseDotEnv, resolveCredentialHeaders } from './config.js'

after(() => {})

test('parseDotEnv 解析注释、空行、引号包裹与键值', () => {
  const vars = parseDotEnv(
    [
      '# 注释行',
      '',
      'PLAIN=value',
      'QUOTED="带 空格 的值"',
      "SINGLE='单引号'",
      'EMPTY=',
      '没有等号的行',
      '  PADDED = 两侧空白  ',
      'TRAILING=value # 尾注释不剥离，值保持原样',
    ].join('\n'),
  )
  assert.deepEqual(vars, {
    PLAIN: 'value',
    QUOTED: '带 空格 的值',
    SINGLE: '单引号',
    EMPTY: '',
    PADDED: '两侧空白',
    TRAILING: 'value # 尾注释不剥离，值保持原样',
  })
})

test('loadDotEnv 文件缺失返回空对象，可解析内容返回键值', async () => {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'yunxi-nutritionist-env-'))
  try {
    assert.deepEqual(loadDotEnv(path.join(dir, '不存在.env')), {})
    const file = path.join(dir, 'real.env')
    await writeFile(file, 'A=1\n# 注释\nB="2"', 'utf8')
    assert.deepEqual(loadDotEnv(file), { A: '1', B: '2' })
  } finally {
    await rm(dir, { recursive: true, force: true })
  }
})

test('loadConfig 取值优先级：显式环境变量 > .env > 内置默认值', async () => {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'yunxi-nutritionist-env-'))
  try {
    const dotenvPath = path.join(dir, '.env')
    await writeFile(dotenvPath, 'PORT=6001\nBACKEND_PORT=6100\n', 'utf8')

    // .env 生效
    const fromFile = loadConfig({ env: {}, argv: [], dotenvPath })
    assert.equal(fromFile.port, 6001)
    assert.equal(fromFile.upstreamUrl, 'http://localhost:6100')
    assert.equal(fromFile.mode, 'dev')

    // 显式环境变量覆盖 .env
    const envWins = loadConfig({ env: { PORT: '7001', BACKEND_PORT: '7100' }, argv: [], dotenvPath })
    assert.equal(envWins.port, 7001)
    assert.equal(envWins.upstreamUrl, 'http://localhost:7100')

    // 无 .env 且无环境变量时落默认值
    const defaults = loadConfig({ env: {}, argv: [], dotenvPath: path.join(dir, '不存在.env') })
    assert.equal(defaults.port, 5173)
    assert.equal(defaults.upstreamUrl, 'http://localhost:40001')
  } finally {
    await rm(dir, { recursive: true, force: true })
  }
})

test('loadConfig upstream 三态：显式 URL > host/port 分量 > 默认', () => {
  const base = { env: {}, argv: [] }
  assert.equal(loadConfig({ ...base, env: { YUNXI_BACKEND_URL: 'http://plat:9000' } }).upstreamUrl, 'http://plat:9000')
  assert.equal(loadConfig({ ...base, env: { BACKEND_HOST: '10.0.0.2', BACKEND_PORT: '40002' } }).upstreamUrl, 'http://10.0.0.2:40002')
  assert.equal(loadConfig(base).upstreamUrl, 'http://localhost:40001')
})

const APP_CREDENTIALS = {
  YUNXI_APP_ID: 'app',
  YUNXI_APP_KEY_ID: 'key',
  YUNXI_APP_SECRET: 'sec',
}

test('loadConfig mode 取自 argv：--prod 为 prod，否则 dev', () => {
  assert.equal(loadConfig({ env: { ...APP_CREDENTIALS }, argv: ['--prod'] }).mode, 'prod')
  assert.equal(loadConfig({ env: {}, argv: [] }).mode, 'dev')
})

test('resolveCredentialHeaders：三头齐备返回应用凭证头', () => {
  const headers = resolveCredentialHeaders({
    mode: 'prod',
    env: { YUNXI_APP_ID: ' app ', YUNXI_APP_KEY_ID: ' key ', YUNXI_APP_SECRET: ' sec ' },
  })
  assert.deepEqual(headers, {
    'X-Yunxi-App-Id': 'app',
    'X-Yunxi-Key-Id': 'key',
    'X-Yunxi-Secret': 'sec',
  })
})

test('resolveCredentialHeaders：部分配置即报错，不得静默降级', () => {
  assert.throws(
    () => resolveCredentialHeaders({ mode: 'dev', env: { YUNXI_APP_ID: 'app' } }),
    /必须同时配置/,
  )
})

test('resolveCredentialHeaders：prod 缺三头 fail-fast', () => {
  assert.throws(() => resolveCredentialHeaders({ mode: 'prod', env: {} }), /生产模式必须配置/)
})

test('resolveCredentialHeaders：dev 缺三头回退平台用户 Basic', () => {
  const headers = resolveCredentialHeaders({ mode: 'dev', env: {} })
  const expected = Buffer.from('admin:yunxi-dev-pass').toString('base64')
  assert.equal(headers.Authorization, `Basic ${expected}`)

  const customized = resolveCredentialHeaders({ mode: 'dev', env: { YUNXI_UI_USER: 'u', YUNXI_UI_PASSWORD: 'p' } })
  assert.equal(customized.Authorization, `Basic ${Buffer.from('u:p').toString('base64')}`)
})
