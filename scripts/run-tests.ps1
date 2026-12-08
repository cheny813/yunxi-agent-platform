#Requires -Version 5.1
<#
.SYNOPSIS
    yunxi 测试矩阵启动器：注入模型密钥环境变量后运行 Maven 测试。
.DESCRIPTION
    框架 ModelProvider 直接读取环境变量（JVM 启动时缓存，测试进程内无法注入），
    测试矩阵依赖一个 dev key 才能装配全链路上下文。本脚本把 start-yunxi.ps1 内置的
    dev key 作为单一来源动态解析（不复制、不持久化），注入本次进程环境后执行 Maven：
      - DASHSCOPE_API_KEY  = dev key（DashScope 标准端点与 MaaS 专属判定端点共用）
      - OPENAI_API_KEY     = dev key（OpenAI 兼容 provider）
      - OPENAI_BASE_URL    = DashScope 兼容端点（qwen4-max 等新版模型）
    start-yunxi.ps1 启动后端时仍以进程级强制覆盖同一 dev key，本脚本不影响其防劫持语义。
.EXAMPLE
    .\scripts\run-tests.ps1                                          # 全 reactor 测试
    .\scripts\run-tests.ps1 -pl yunxi-runtime -am test               # 单模块
    .\scripts\run-tests.ps1 "-Dtest=RuntimeAgentCatalogTest" test    # 指定测试类
#>
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$MavenArgs = @('test')
)

$ErrorActionPreference = 'Stop'

# 统一控制台输出编码，消除 Maven 中文日志乱码。
try { chcp 65001 | Out-Null } catch { }
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# 从启动脚本提取 dev key（单一来源）：匹配 $DevDashscopeKey = '...' 行。
$scriptDir = Split-Path -Parent $PSScriptRoot
$starterPath = Join-Path $scriptDir 'start-yunxi.ps1'
if (-not (Test-Path $starterPath)) {
    Write-Error "未找到启动脚本: $starterPath"
    exit 1
}
$starter = [IO.File]::ReadAllText($starterPath, [Text.Encoding]::UTF8)
# 单引号字符串承载正则（\$ 为正则转义，双引号内反引号转义无法表达该形态）。
$pattern = '(?m)^\s*\$DevDashscopeKey\s*=\s*''([^'']+)'''
$match = [regex]::Match($starter, $pattern)
if (-not $match.Success -or -not $match.Groups[1].Value) {
    Write-Error "未能从 start-yunxi.ps1 解析 DevDashscopeKey，请检查脚本第 72 行形态。"
    exit 1
}
$key = $match.Groups[1].Value

# 仅注入本次进程环境，传递给 Maven fork 的测试 JVM；不持久化。
$env:DASHSCOPE_API_KEY = $key
$env:OPENAI_API_KEY = $key
$env:OPENAI_BASE_URL = 'https://dashscope.aliyuncs.com/compatible-mode/v1'

Write-Host "==> 测试环境已注入（dev key 来源: start-yunxi.ps1，仅本次进程生效）"
Write-Host "==> mvn -o $($MavenArgs -join ' ')"

& mvn -o @MavenArgs
exit $LASTEXITCODE
