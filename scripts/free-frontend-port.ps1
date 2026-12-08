param(
  [Parameter(Mandatory = $true)][int]$Port,
  [Parameter(Mandatory = $true)][string]$Markers
)

$ErrorActionPreference = 'Stop'
$markerList = @($Markers -split ',' | Where-Object { $_.Trim() } | ForEach-Object { $_.Trim() })

$connections = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if (-not $connections) { exit 0 }

$ownerIds = @($connections.OwningProcess | Sort-Object -Unique)
foreach ($ownerId in $ownerIds) {
  if ($ownerId -eq $PID) { continue }

  $process = Get-CimInstance Win32_Process -Filter "ProcessId = $ownerId" -ErrorAction SilentlyContinue
  $commandLine = if ($process) { [string]$process.CommandLine } else { '' }

  $ownedByThisFrontend = $false
  foreach ($marker in $markerList) {
    if ($commandLine -like "*$marker*") {
      $ownedByThisFrontend = $true
      break
    }
  }

  if (-not $ownedByThisFrontend) {
    throw "[port-guard] 端口 $Port 被非本仓前端进程 PID $ownerId 占用；未停止。命令行：$commandLine"
  }

  Write-Host "[port-guard] 端口 $Port 被本仓前端进程 PID $ownerId 占用，正在停止..."
  Stop-Process -Id $ownerId -Force -ErrorAction Stop
}

exit 0
