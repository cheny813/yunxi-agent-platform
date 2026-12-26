#Requires -Version 5.1
<#
.SYNOPSIS
    yunxi Agent Platform 统一启动脚本（PowerShell 版）
.DESCRIPTION
    构建并启动后端（yunxi-app），可选一并拉起前端 dev server（yunxi-nutritionist-web）。
    支持 Normal / Fast 两种模式：
      Normal：先 mvn clean 打包安装全部上游模块，再启动（clean 保证资源改名/删除后产物无残留）；
      Fast：跳过打包，直接 spring-boot:run（要求此前已 install）。
    启动前会强制释放目标端口（结束占用该端口的任意旧实例），避免端口冲突导致静默失败。
    支持的大模型见 yunxi-config/src/main/resources/config/models.yml 的 yunxi.models（云端 DashScope + 本地 Ollama）。
.EXAMPLE
    .\start-yunxi.ps1            # 自动打包后启动（端口 40001，日志写入 tmp\app40001.log）
    .\start-yunxi.ps1 -Fast      # 快速启动（已打包）
    .\start-yunxi.ps1 -Web       # 一并拉起前端 dev server（http://localhost:5173）
    .\start-yunxi.ps1 -Port 8080 # 自定义后端端口
    .\start-yunxi.ps1 -Console   # 前台启动，日志直接输出到控制台（Ctrl+C 停止，不看文件）
#>

param(
    [switch]$Fast,
    [switch]$Web,
    [int]$Port = 40001,
    [switch]$Console,
    [string]$DashscopeKey = ''
)

$ErrorActionPreference = 'Stop'

# 统一控制台与 JVM 输出编码为 UTF-8，消除 Maven/javac 中文日志乱码。
# ① chcp 65001：External 进程直接写控制台时按 GBK 渲染，必须切代码页否则乱码；
# ② [Console]::OutputEncoding：PowerShell 读取外部进程输出按 UTF-8 解码；
# ③ MAVEN_OPTS / JAVA_TOOL_OPTIONS：Maven 主 JVM 与 fork 子 JVM（compiler 等）一律 UTF-8 输出。
try { chcp 65001 | Out-Null } catch { }
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$utf8Args = "-Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8"
$env:MAVEN_OPTS = $utf8Args
$env:JAVA_TOOL_OPTIONS = $utf8Args

# 按监听端口结束占用进程（覆盖 jar / mvn / 任意方式拉起的实例，不误伤其他 java）。
function Stop-ProcessByPort {
    param([int]$TargetPort)
    try {
        $lines = netstat -ano | Select-String ":$TargetPort\s" | Where-Object { $_ -match 'LISTENING' }
        $procIds = @()
        foreach ($l in $lines) {
            if ($l -match '\s+(\d+)\s*$') { $procIds += $Matches[1] }
        }
        $procIds = $procIds | Sort-Object -Unique
        # 注意：$pid 与 PowerShell 只读变量 $PID 不区分大小写，循环变量必须用其他名字（如 $procId），
        # 否则赋值会抛“无法覆盖变量 PID，因为该变量为只读变量或常量”，导致端口检测被跳过。
        foreach ($procId in $procIds) {
            if ($procId -and [int]$procId -ne $PID) {
                Write-Host "[INFO] 端口 $TargetPort 被 PID $procId 占用，正在终止..." -ForegroundColor Yellow
                Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
            }
        }
    } catch {
        Write-Host "[WARN] 端口查询失败: $_" -ForegroundColor Yellow
    }
}

# 切换到脚本所在目录，避免相对路径错乱。
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Definition
Set-Location $scriptDir

# 后台进程启动器（无控制台 + 日志重定向），供后端与前端共用。
. (Join-Path $scriptDir 'scripts\Start-DetachedProcess.ps1')

# 大模型密钥：本脚本随仓库发布，不得携带任何真实密钥。密钥来源（按优先级）：
#   1. 脚本参数 -DashscopeKey 显式传入（变量传递，不落地、不持久化）；
#   2. 仓库根 local-dev-secrets.ps1（gitignored，本地自行创建：
#        $DevDashscopeKey = '<your-dashscope-api-key>'）；
#   3. 以上均缺失时拒绝启动——判定端点（remote-systemone 模式）无合法降级，缺 key 后端必然启动失败。
# 强制以进程级变量写入，不读取任何预置于系统/用户/会话作用域的旧值，
# 避免机器上残留的旧值劫持发往模型服务的 key。
# 安全提示：真实密钥只写在 gitignored 的本地文件中；泄露请立即在 DashScope 控制台吊销并更换。
$localSecretsPath = Join-Path $scriptDir 'local-dev-secrets.ps1'
$DevDashscopeKey = ''
if (Test-Path $localSecretsPath) {
    . $localSecretsPath
}
if (-not $DashscopeKey -and -not $DevDashscopeKey) {
    Write-Error "缺少模型密钥：请以 -DashscopeKey 传入，或在仓库根创建 local-dev-secrets.ps1（gitignored）并写入 `$DevDashscopeKey = '<your-dashscope-api-key>'。真实密钥不得写入任何随仓库发布的文件；泄露请立即在 DashScope 控制台吊销并更换。"
    exit 1
}
# 仅在本进程内写入，作为子进程（后端 JVM）的环境变量传递给模型服务；仅在本次启动进程内生效，不持久化。
$env:DASHSCOPE_API_KEY = if ($DashscopeKey) { $DashscopeKey } else { $DevDashscopeKey }
# OpenAI 兼容 provider：DashScope 新版模型（qwen4-max 等）只暴露兼容端点，
# 经框架 OpenAIModelProvider 的环境变量口子注入 base-url / key（进程内，不持久化）。
$env:OPENAI_BASE_URL = 'https://dashscope.aliyuncs.com/compatible-mode/v1'
$env:OPENAI_API_KEY = $env:DASHSCOPE_API_KEY
# 本地开发默认值，与前端 dev 代理（vite.config.js 注入的 admin:yunxi-dev-pass）保持一致，
# 使浏览器对 /api 的请求被代理透明鉴权、不弹出原生密码框。
# 此脚本是本地 dev 启动器，且前端 dev 代理（vite.config.js）硬编码注入 admin:yunxi-dev-pass，
# 故强制以进程级变量写入同一 dev 口令，不读取任何预置于系统/用户/会话作用域的旧值，
# 避免启动终端里残留的旧口令（如旧随机口令）劫持导致前后端口令不一致而 401。
# 口令仅在本次启动进程内生效、传递给后端，不持久化到系统或用户作用域；生产部署不通过此脚本启动，经网关鉴权。
$env:YUNXI_SECURITY_USER_PASSWORD = 'yunxi-dev-pass'
# 每次启动把管理员口令重置回上述 dev 口令：口令真相源在数据库（admin_credential），
# 在管理端「账号安全」改过口令后库里凭证即与 dev 口令分叉，后续启动沿用库中旧凭证会莫名 401。
# dev 启动器固定 reset，保证本脚本启动的后端口令恒等于 yunxi-dev-pass；生产部署绝不这样启动，
# reset 通道仅供口令找回（见 yunxi.security.reset-admin-credential 语义）。
$env:YUNXI_SECURITY_RESET_ADMIN_CREDENTIAL = 'true'

# PostgreSQL 前置检查：ConfigCenter 默认后端为 yunxi.config.backend=postgres，数据库不可达时应用会 fail-fast
# （构造器抛异常 → Spring Bean 创建失败），报错只写在后端日志里难以排查。此处提前探测并给出明确指引。
# 只探测、不自动拉起 Docker——保持现有启动习惯（用户自行决定何时启停容器）。
if (-not $env:POSTGRES_JDBC_URL) { $env:POSTGRES_JDBC_URL = 'jdbc:postgresql://localhost:5432/yunxi_agent_platform' }
if (-not $env:POSTGRES_USER) { $env:POSTGRES_USER = 'postgres' }
if (-not $env:POSTGRES_PASSWORD) { $env:POSTGRES_PASSWORD = 'postgres' }
$postgresUrl = $env:POSTGRES_JDBC_URL
$postgresHostPort = if ($postgresUrl -match 'jdbc:postgresql://([^:/]+)(?::(\d+))?') {
    @{ Host = $Matches[1]; Port = if ($Matches[2]) { [int]$Matches[2] } else { 5432 } }
} else {
    @{ Host = 'localhost'; Port = 5432 }
}
$postgresReachable = $false
try {
    $client = New-Object System.Net.Sockets.TcpClient
    $iar = $client.BeginConnect($postgresHostPort.Host, $postgresHostPort.Port, $null, $null)
    $postgresReachable = $iar.AsyncWaitHandle.WaitOne(2000, $false) -and $client.Connected
    $client.Close()
} catch { $postgresReachable = $false }
if (-not $postgresReachable) {
    Write-Error "PostgreSQL 不可达 ($($postgresHostPort.Host):$($postgresHostPort.Port))，ConfigCenter 唯一真相源将无法启动。`n请先启动 Docker PostgreSQL：`n  docker compose -f deploy/infra/docker-compose.yml up -d postgres`n（生产 ConfigCenter 只支持 PostgreSQL，无内存/Nacos 后端可切换。）"
    exit 1
}
Write-Host "==> PostgreSQL 可达: $($postgresHostPort.Host):$($postgresHostPort.Port)"

# 释放目标端口，避免旧实例端口冲突导致静默失败。
Stop-ProcessByPort -TargetPort $Port

# 构建（Normal 模式）：clean 后安装全部上游模块到本地仓库。
# 必须带 clean：Maven resources 增量拷贝"只增不删"，资源改名/删除后 target/classes
# 会残留旧目录并被打进 jar（教训见 .codebuddy/rules/dev-engineering-lessons.md 条目 19）。
# 端口已在上方 Stop-ProcessByPort 释放，jar 不被运行中 JVM 锁定，clean 可正常删除。
if (-not $Fast) {
    Write-Host "==> 正在打包安装后端模块（mvn -o clean -pl yunxi-app -am install -DskipTests）..."
    cmd /c "mvn -o clean -pl yunxi-app -am install -DskipTests"
    if ($LASTEXITCODE -ne 0) { Write-Error "mvn install 失败"; exit 1 }
}

# 启动命令：优先用已构建的 fat jar（含全部依赖，不依赖本地仓库的旧模块 jar）；
# 找不到 jar 时才回退 spring-boot:run（此时要求此前已 mvn install）。
# 统一以「可执行文件 + 参数数组」表达，前台与后台共用同一份定义，不存在两套启动形态。
$execJar = Get-ChildItem -Path (Join-Path $PSScriptRoot 'yunxi-app\target') -Filter 'yunxi-app-*-exec.jar' -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($execJar) {
    $launchExe = 'java.exe'
    $launchArgs = @('-jar', $execJar.FullName, "--server.port=$Port")
    Write-Host "==> 使用 fat jar 启动: $($execJar.Name)"
} else {
    # mvn 在 Windows 上是 mvn.cmd，不能直接 CreateProcess；由 helper 的 cmd 包装层承载。
    $launchExe = 'mvn'
    $launchArgs = @('-o', '-pl', 'yunxi-app', 'spring-boot:run', "-Dspring-boot.run.arguments=--server.port=$Port")
    Write-Host "==> 未找到 fat jar，回退 spring-boot:run（需已 mvn install）"
}

# 前台控制台模式：直接在控制台跑，日志实时可见（Ctrl+C 停止）。
if ($Console) {
    Write-Host "==> 前台启动后端（端口 $Port，日志输出到控制台，Ctrl+C 停止）..."
    Write-Host "    管理员口令: $env:YUNXI_SECURITY_USER_PASSWORD"
    & $launchExe @launchArgs
    exit $LASTEXITCODE
}

# 后台启动后端，日志写入 tmp\app<Port>.log。
# 后台进程不挂任何控制台：Windows 会为 Start-Process 启动的 cmd.exe 新建一个可见控制台窗口，
# 该窗口被关闭 / 宿主被杀 / 会话注销时，系统向窗口内进程投递 CTRL_CLOSE_EVENT，
# JDK 把它映射为 SIGTERM；若 JVM 此时连 SIGTERM handler 线程都创建不出来，shutdown hook 不执行，
# 进程被直接抹掉、端口瞬间释放（表现为“后端莫名消失”）。DETACHED_PROCESS 从根上排除该事件来源。
Write-Host "==> 正在启动后端（端口 $Port）..."
$backendLog = Join-Path $PSScriptRoot "tmp\app$Port.log"
$backendProcId = Start-DetachedProcess -FilePath $launchExe `
    -ArgumentList $launchArgs `
    -WorkingDirectory $PSScriptRoot `
    -LogPath $backendLog
Write-Host "后端 PID = $backendProcId；日志: $backendLog"

# 轮询健康检查，直到就绪或超时。
Write-Host "==> 等待后端就绪（轮询 /actuator/health）..."
$ready = $false
for ($i = 0; $i -lt 60; $i++) {
    try {
        $code = (curl.exe -s -o NUL -w '%{http_code}' "http://localhost:$Port/actuator/health")
        if ($code -eq '200') { $ready = $true; break }
    } catch { }
    Start-Sleep -Seconds 2
}
if (-not $ready) { Write-Error "后端未在预期时间内就绪，详见 $backendLog"; exit 1 }
Write-Host "==> 后端就绪: http://localhost:$Port/actuator/health"

# 可选：一并拉起前端 dev server。
if ($Web) {
    Write-Host "==> 正在启动前端（yunxi-nutritionist-web）..."
    # 释放 5173，避免残留的旧 vite 实例占用端口导致新 dev server 静默跳到 5174，
    # 而浏览器仍访问 5173 命中旧实例（vite 默认会在端口被占时自动 +1，不报错）。
    Stop-ProcessByPort -TargetPort 5173
    $feDir = Join-Path $PSScriptRoot 'yunxi-nutritionist-web'
    Push-Location $feDir
    try {
        if (-not (Test-Path node_modules)) { cmd /c 'npm install' }
    } finally {
        Pop-Location
    }
    $frontendLog = Join-Path $PSScriptRoot "tmp\web5173.log"
    # npm 在 Windows 上是 npm.cmd，不能直接 CreateProcess；由 helper 的 cmd 包装层承载。
    $frontendProcId = Start-DetachedProcess -FilePath 'npm' `
        -ArgumentList 'run', 'dev' `
        -WorkingDirectory $feDir `
        -LogPath $frontendLog
    Write-Host "前端 PID = $frontendProcId；请访问 http://localhost:5173（日志: $frontendLog）"
}

Write-Host ''
Write-Host '==> 启动完成。'
Write-Host "    后端: http://localhost:$Port  （管理员口令: $env:YUNXI_SECURITY_USER_PASSWORD）"
if ($Web) { Write-Host '    前端: http://localhost:5173' }
Write-Host "    停止后端: Get-NetTCPConnection -LocalPort $Port | ForEach-Object { Stop-Process -Id `$_.OwningProcess -Force }"

