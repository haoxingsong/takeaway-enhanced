<#
.SYNOPSIS
    苍穹外卖增强版 - 日志查看脚本
.DESCRIPTION
    跟踪应用容器日志，Ctrl+C 退出。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\logs.ps1
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\logs.ps1 -Service mysql
#>
param(
    [string]$Service = 'app',
    [int]$Tail = 200
)

$ErrorActionPreference = 'Continue'
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $scriptDir
Set-Location $root

$dockerExe = $null
$dockerBin = Join-Path $env:ProgramFiles 'Docker\Docker\resources\bin\docker.exe'
if (Get-Command docker -ErrorAction SilentlyContinue) {
    $dockerExe = 'docker'
} elseif (Test-Path $dockerBin) {
    $dockerExe = $dockerBin
}

if (-not $dockerExe) {
    Write-Host "未检测到 Docker。" -ForegroundColor Red
    exit 1
}

$dockerCmdInfo = Get-Command $dockerExe -ErrorAction SilentlyContinue
if ($dockerCmdInfo) {
    $dockerDir = Split-Path -Parent $dockerCmdInfo.Source
    if ($dockerDir -and ($env:PATH -notlike "*$dockerDir*")) {
        $env:PATH = $dockerDir + ';' + $env:PATH
    }
}

& $dockerExe compose logs -f --tail=$Tail $Service
