param([int]$Port = 5174)

$ErrorActionPreference = 'Stop'
$webRoot = $PSScriptRoot

& (Join-Path (Split-Path -Parent $PSScriptRoot) 'scripts\free-frontend-port.ps1') -Port $Port -Markers 'yunxi-admin-web'

Write-Host "==> npm install ($webRoot)"
npm --prefix $webRoot install
if ($LASTEXITCODE -ne 0) { throw 'npm install failed' }

Write-Host '==> npm run build (type-check + vite build)'
npm --prefix $webRoot run build
if ($LASTEXITCODE -ne 0) { throw 'npm run build failed' }

Write-Host "==> npm run preview on http://localhost:$Port/admin/"
npm --prefix $webRoot run preview -- --port $Port --strictPort
