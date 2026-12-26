param([int]$Port = 8081, [switch]$Console)

# 启动 Java BFF（凭证注入收口在本脚本；前端 start-web.ps1 不再读任何凭证）。
# 默认后台启动，日志收口到仓库根 logs/nutritionist-web/；-Console 前台启动，日志直出控制台（Ctrl+C 停止）。
# 用法：.\start-bff.ps1 [-Console]
$ErrorActionPreference = "Stop"
$webRoot = $PSScriptRoot
$repoRoot = Split-Path -Parent $webRoot

# ===== 应用凭证三头：在平台管理控制台（yunxi-admin-web，默认 http://localhost:5174/admin/）
#       登记租户 → 注册应用 → 创建凭证后，把三项真实值填进仓库根 local-dev-secrets.ps1。 =====
# 真实值只写在 local-dev-secrets.ps1（gitignored，不随仓库发布、不进任何提交）：
#   $BffAppId  = '<app-id>'
#   $BffKeyId  = '<key-id>'
#   $BffSecret = '<secret>'
# 也可用同名环境变量传入（进程级，不落地）。
$localSecretsPath = Join-Path $repoRoot 'local-dev-secrets.ps1'
if (Test-Path -LiteralPath $localSecretsPath) {
    . $localSecretsPath
}
$env:YUNXI_BFF_APP_ID = if ($BffAppId) { $BffAppId } else { $env:YUNXI_BFF_APP_ID }
$env:YUNXI_BFF_KEY_ID = if ($BffKeyId) { $BffKeyId } else { $env:YUNXI_BFF_KEY_ID }
$env:YUNXI_BFF_SECRET = if ($BffSecret) { $BffSecret } else { $env:YUNXI_BFF_SECRET }

# 平台地址：默认 http://localhost:40001（java-bff 内置默认）；非默认端口时在下面一行解开注释。
# $env:YUNXI_BFF_BASE_URL = "http://localhost:40001"

# fail-fast：占位符未替换即中止，绝不以缺凭证状态启动 BFF。
$required = @('YUNXI_BFF_APP_ID', 'YUNXI_BFF_KEY_ID', 'YUNXI_BFF_SECRET')
foreach ($name in $required) {
  $item = Get-Item -Path "Env:$name" -ErrorAction SilentlyContinue
  if (-not $item -or [string]::IsNullOrWhiteSpace($item.Value) -or $item.Value -like "<*>") {
    throw "凭证未配置：$name。请在仓库根 local-dev-secrets.ps1（gitignored）写入平台管理控制台签发的真实值（勿写入前端 .env，也勿提交进仓库）。"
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
# 后台进程用仓库统一的无控制台启动器（scripts\Start-DetachedProcess.ps1）：
# Start-Process 会为 cmd.exe 新建一个可见控制台窗口，窗口被关闭 / 宿主被杀时系统向窗口内进程投递
# CTRL_CLOSE_EVENT，JDK 映射为 SIGTERM，进程被连带杀掉；无控制台启动从根上排除该事件来源。
# mvn 在 Windows 上是 mvn.cmd，不能直接 CreateProcess；由 helper 的 cmd 包装层承载。
# 子进程继承父进程环境变量（CreateProcess 的 lpEnvironment 传 NULL），故上方注入的凭证能到达 BFF。
. (Join-Path $repoRoot 'scripts\Start-DetachedProcess.ps1')
$bffProcId = Start-DetachedProcess -FilePath 'mvn' `
  -ArgumentList '-f', 'java-bff/pom.xml', 'spring-boot:run' `
  -WorkingDirectory $webRoot `
  -LogPath $bffOut `
  -StdErrPath $bffErr

# fail-fast：BFF 进程提前退出或超时未监听端口即中止。
$deadline = (Get-Date).AddSeconds(120)
$ready = $false
while ((Get-Date) -lt $deadline) {
  if (-not (Get-Process -Id $bffProcId -ErrorAction SilentlyContinue)) { break }
  if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
    $ready = $true
    break
  }
  Start-Sleep -Seconds 2
}
if (-not $ready) {
  Stop-Process -Id $bffProcId -Force -ErrorAction SilentlyContinue
  throw "Java BFF 未在端口 $Port 就绪，已中止启动。请查看日志：$bffErr"
}

Write-Host "Java BFF 已就绪：http://localhost:$Port（PID = $bffProcId）"
Write-Host "实时查看日志：Get-Content -Tail 50 -Wait '$bffOut'"
