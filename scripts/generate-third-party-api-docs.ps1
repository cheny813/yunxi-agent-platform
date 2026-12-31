#Requires -Version 5.1
<#
.SYNOPSIS
    从运行中的平台拉取第三方应用接口 OpenAPI 规范并生成 Markdown 文档。
.EXAMPLE
    .\scripts\generate-third-party-api-docs.ps1 -BaseUrl http://localhost:40001
#>
param(
    [string]$BaseUrl = 'http://localhost:40001',
    [string]$Group = 'third-party'
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$root = Split-Path -Parent $PSScriptRoot
$jsonPath = Join-Path $root "docs/guide/openapi/$Group.json"
$mdPath = Join-Path $root "docs/guide/$Group-api.md"
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $jsonPath) | Out-Null

$url = "$BaseUrl/v3/api-docs/$Group"
Write-Host "==> 拉取 $url"
Invoke-WebRequest -Uri $url -UseBasicParsing -OutFile $jsonPath

$renderer = Join-Path $root 'scripts/render_openapi_md.py'
python $renderer $jsonPath $mdPath
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
Write-Host "==> 已生成 $jsonPath 与 $mdPath"
