param([int]$Port = 8081, [switch]$Console)

# 启动 Java BFF（凭证注入收口在本脚本；前端 start-web.ps1 不再读任何凭证）。
# 默认后台启动，日志收口到仓库根 logs/nutritionist-web/；-Console 前台启动，日志直出控制台（Ctrl+C 停止）。
# 用法：.\start-bff.ps1 [-Console]
$ErrorActionPreference = "Stop"
$webRoot = $PSScriptRoot
$repoRoot = Split-Path -Parent $webRoot

# ===== 应用凭证三头：在平台管理控制台（yunxi-admin-web，默认 http://localhost:5174/admin/）
#       登记租户 → 注册应用 → 创建凭证后，把三项真实值填进下面的占位符。 =====
$env:YUNXI_BFF_APP_ID  = "yunxi-nutritionist-web"
$env:YUNXI_BFF_KEY_ID  = "7c3c603d-8bb3-4229-8e83-a1721d277c07"
$env:YUNXI_BFF_SECRET  = "7KBwKHiCv0vOcDPy7MEIbO6p78-dFFhxPco-PZo00ak"

# 平台地址：默认 http://localhost:40001（java-bff 内置默认）；非默认端口时在下面一行解开注释。
# $env:YUNXI_BFF_BASE_URL = "http://localhost:40001"

# fail-fast：占位符未替换即中止，绝不以缺凭证状态启动 BFF。
$required = @('YUNXI_BFF_APP_ID', 'YUNXI_BFF_KEY_ID', 'YUNXI_BFF_SECRET')
foreach ($name in $required) {
  $item = Get-Item -Path "Env:$name" -ErrorAction SilentlyContinue
  if (-not $item -or [string]::IsNullOrWhiteSpace($item.Value) -or $item.Value -like "<*>") {
    throw "凭证未配置：$name。请在本脚本顶部填入平台管理控制台签发的真实值（勿写入前端 .env）。"
  }
}

# 端口释放：仅停止可识别为本仓示例 BFF 的占用进程。
# spring-boot:run 在 Spring Boot 3.5+ 经临时 argfile（spring-boot-<id>.argfile）传递 classpath，
# 命令行不再含 spring-boot:run 与模块路径，故额外以 BFF 主类名识别该形态。
& (Join-Path $repoRoot 'scripts\free-frontend-port.ps1') -Port $Port -Markers 'nutritionist-bff,java-bff,spring-boot:run,NutritionistBffApplication'

if ($Console) {
  # 前台直出：mvn spring-boot:run 输出（含凭证缺失 fail-fast 与代理日志）直接显示在控制台。
  Write-Host "==> 前台启动 Java BFF（端口 $Port，日志输出到控制台，Ctrl+C 停止）..."
  Push-Location $webRoot
  try {
    mvn -f java-bff/pom.xml spring-boot:run
    if ($LASTEXITCODE -ne 0) { throw "BFF 启动失败，退出码 $LASTEXITCODE" }
  } finally {
    Pop-Location
  }
  return
}

$logDir = Join-Path $repoRoot "logs\nutritionist-web"
New-Item -ItemType Directory -Path $logDir -Force | Out-Null
$bffOut = Join-Path $logDir "bff.out.log"
$bffErr = Join-Path $logDir "bff.err.log"

Write-Host "启动 Java BFF（端口 $Port），日志收口至：$logDir"
# 统一交给 cmd.exe /c，由 cmd 的 PATHEXT 解析 mvn（可能是 mvn.cmd），规避 Start-Process 的 Win32 限制。
$bffCmd = '/c mvn -f java-bff/pom.xml spring-boot:run > "' + $bffOut + '" 2> "' + $bffErr + '"'
$bffProc = Start-Process -FilePath "cmd.exe" -WorkingDirectory $webRoot -ArgumentList $bffCmd -WindowStyle Hidden -PassThru

# fail-fast：BFF 进程提前退出或超时未监听端口即中止。
$deadline = (Get-Date).AddSeconds(120)
$ready = $false
while ((Get-Date) -lt $deadline) {
  if ($bffProc.HasExited) { break }
  if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
    $ready = $true
    break
  }
  Start-Sleep -Seconds 2
}
if (-not $ready) {
  if (-not $bffProc.HasExited) { Stop-Process -Id $bffProc.Id -Force -ErrorAction SilentlyContinue }
  throw "Java BFF 未在端口 $Port 就绪，已中止启动。请查看日志：$bffErr"
}

Write-Host "Java BFF 已就绪：http://localhost:$Port"
Write-Host "实时查看日志：Get-Content -Tail 50 -Wait '$bffOut'"
