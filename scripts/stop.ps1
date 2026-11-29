<#
.SYNOPSIS
    苍穹外卖增强版 - 停止脚本
.DESCRIPTION
    停止并移除容器；-RemoveVolumes 会同时删除 MySQL/Redis/RabbitMQ 数据卷（下次启动重新初始化数据库）。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\stop.ps1
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\stop.ps1 -RemoveVolumes
#>
param(
    [switch]$RemoveVolumes
)

# PowerShell 5.1 会将原生命令的 stderr 进度信息视为错误，这里统一用 Continue + $LASTEXITCODE 判断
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
    Write-Host "未检测到 Docker，无需停止。" -ForegroundColor Yellow
    exit 0
}

$dockerCmdInfo = Get-Command $dockerExe -ErrorAction SilentlyContinue
if ($dockerCmdInfo) {
    $dockerDir = Split-Path -Parent $dockerCmdInfo.Source
    if ($dockerDir -and ($env:PATH -notlike "*$dockerDir*")) {
        $env:PATH = $dockerDir + ';' + $env:PATH
    }
}

& $dockerExe info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host "Docker 引擎未运行，容器已处于停止状态。" -ForegroundColor Yellow
    exit 0
}

if ($RemoveVolumes) {
    Write-Host "警告：将删除 MySQL/Redis/RabbitMQ 数据卷，数据不可恢复。" -ForegroundColor Red
    $answer = Read-Host "确认继续？输入 y 确认"
    if ($answer -ne 'y') {
        Write-Host "已取消。" -ForegroundColor Yellow
        exit 0
    }
    & $dockerExe compose down -v
} else {
    & $dockerExe compose down
}

if ($LASTEXITCODE -eq 0) {
    Write-Host "服务已停止。" -ForegroundColor Green
} else {
    Write-Host "停止失败，请检查 Docker 状态。" -ForegroundColor Red
    exit 1
}
