param([int]$Port = 5180, [switch]$Console)

# 只启动 Vite 前端（多页站）；Java BFF 由 start-bff.ps1 单独启动（凭证注入收口在该脚本）。
# 启动前会经端口守卫强制停掉可识别为本仓前端的旧实例（vite 端口被占时会静默 +1，必须先释放）。
# 前端把 /api /v1 /js /bff 代理到 Java BFF（默认 http://localhost:8081），BFF 未启动时代理路径会失败。
# 用法示例：
#   .\start-web.ps1            # 后台启动 Vite（端口 5180，日志写入 logs\nutritionist-web\dev.out.log）
#   .\start-web.ps1 -Console   # 前台启动，日志直接输出到控制台（Ctrl+C 停止）
#   .\start-web.ps1 -Port 3000 # 自定义端口
$ErrorActionPreference = "Stop"
$webRoot = $PSScriptRoot
$repoRoot = Split-Path -Parent $webRoot

# 端口释放：仅停止可识别为本仓前端的占用进程。
& (Join-Path $repoRoot 'scripts\free-frontend-port.ps1') -Port $Port -Markers 'yunxi-nutritionist-web'

if ($Console) {
  # 前台直出：与 admin-web 的 start-web.ps1 同形态，Vite 输出直接显示在控制台。
  Write-Host "==> 前台启动 Vite（端口 $Port，日志输出到控制台，Ctrl+C 停止）..."
  Push-Location $webRoot
  try {
    npm run dev -- --port $Port --strictPort
    if ($LASTEXITCODE -ne 0) { throw "Vite 启动失败，退出码 $LASTEXITCODE" }
  } finally {
    Pop-Location
  }
  return
}

$logDir = Join-Path $repoRoot "logs\nutritionist-web"
New-Item -ItemType Directory -Path $logDir -Force | Out-Null

Write-Host "启动 Vite 开发服务器（端口 $Port），日志收口至：$logDir"
# Vite 把 /api /v1 /js /bff 代理到 Java BFF（默认 http://localhost:8081）；BFF 未启动时代理路径会失败。
# Vite 不读 PORT 环境变量，端口必须显式 --port --strictPort 传入，否则会静默跳到相邻端口。
# 后台进程用仓库统一的无控制台启动器（scripts\Start-DetachedProcess.ps1）：
# Start-Process 会为 cmd.exe 新建一个可见控制台窗口，窗口被关闭 / 宿主被杀时系统向窗口内进程投递
# CTRL_CLOSE_EVENT，JDK 映射为 SIGTERM，进程被连带杀掉；无控制台启动从根上排除该事件来源。
# npm 在 Windows 上是 npm.cmd，不能直接 CreateProcess；由 helper 的 cmd 包装层承载。
. (Join-Path $repoRoot 'scripts\Start-DetachedProcess.ps1')
$webProcId = Start-DetachedProcess -FilePath 'npm' `
  -ArgumentList 'run', 'dev', '--', '--port', "$Port", '--strictPort' `
  -WorkingDirectory $webRoot `
  -LogPath (Join-Path $logDir "dev.out.log") `
  -StdErrPath (Join-Path $logDir "dev.err.log")

Write-Host "已启动（PID = $webProcId）。前端 http://localhost:$Port/pages/recipe-make.html"
Write-Host "实时查看日志："
Write-Host "  Get-Content -Tail 50 -Wait '$logDir\dev.out.log'"
