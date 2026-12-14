#Requires -Version 5.1
<#
.SYNOPSIS
    yunxi 测试矩阵启动器：注入模型密钥环境变量后运行 Maven 测试。
.DESCRIPTION
    框架 ModelProvider 直接读取环境变量（JVM 启动时缓存，测试进程内无法注入），
    测试矩阵依赖一个 dev key 才能装配全链路上下文。本脚本从仓库根 local-dev-secrets.ps1
    （gitignored，不入库）读取 dev key 作为单一来源（不复制、不持久化），注入本次进程
    环境后执行 Maven：
      - DASHSCOPE_API_KEY  = dev key（DashScope 标准端点与 MaaS 专属判定端点共用）
      - OPENAI_API_KEY     = dev key（OpenAI 兼容 provider）
      - OPENAI_BASE_URL    = DashScope 兼容端点（qwen4-max 等新版模型）
    start-yunxi.ps1 启动后端时仍以进程级强制覆盖同一 dev key，本脚本不影响其防劫持语义。
.EXAMPLE
    .\scripts\run-tests.ps1                                          # 全 reactor 测试
    .\scripts\run-tests.ps1 -pl yunxi-runtime -am test               # 单模块
    .\scripts\run-tests.ps1 "-Dtest=AgentSpecPublishGateTest" test         # 指定测试类
#>
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$MavenArgs = @('test')
)

$ErrorActionPreference = 'Stop'

# 统一控制台输出编码，消除 Maven 中文日志乱码。
try { chcp 65001 | Out-Null } catch { }
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# 从本地密钥文件读取 dev key（单一来源，gitignored，不入库）。
$scriptDir = Split-Path -Parent $PSScriptRoot
$secretsPath = Join-Path $scriptDir 'local-dev-secrets.ps1'
if (-not (Test-Path $secretsPath)) {
    Write-Error "未找到仓库根 local-dev-secrets.ps1（gitignored）。请创建该文件并写入 `$DevDashscopeKey = '<your-dashscope-api-key>'。"
    exit 1
}
. $secretsPath
if (-not $DevDashscopeKey) {
    Write-Error "local-dev-secrets.ps1 未设置 `$DevDashscopeKey。"
    exit 1
}
$key = $DevDashscopeKey

# 仅注入本次进程环境，传递给 Maven fork 的测试 JVM；不持久化。
$env:DASHSCOPE_API_KEY = $key
$env:OPENAI_API_KEY = $key
$env:OPENAI_BASE_URL = 'https://dashscope.aliyuncs.com/compatible-mode/v1'

Write-Host "==> 测试环境已注入（dev key 来源: local-dev-secrets.ps1，仅本次进程生效）"
Write-Host "==> mvn -o $($MavenArgs -join ' ')"

& mvn -o @MavenArgs
exit $LASTEXITCODE
