<#
.SYNOPSIS
    苍穹外卖增强版 - Docker 环境安装脚本（Windows 11 家庭版）
.DESCRIPTION
    以管理员身份运行，完成：
    1. 安装/启用 WSL2（Docker Desktop 在家庭版上的必要依赖）
    2. 通过 winget 安装 Docker Desktop
    3. 输出重启与首次启动说明
    日志：<项目根目录>\logs\docker-install.log
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\install-docker.ps1
#>
#Requires -RunAsAdministrator

$ErrorActionPreference = 'Continue'
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $scriptDir
$logDir = Join-Path $root 'logs'
if (-not (Test-Path $logDir)) {
    New-Item -Path $logDir -ItemType Directory -Force | Out-Null
}
$logPath = Join-Path $logDir 'docker-install.log'
$startedMarker = Join-Path $logDir 'docker-install-started.txt'
$exitMarker = Join-Path $logDir 'docker-install-exit.txt'
Set-Content -Path $startedMarker -Value ((Get-Date).ToString('s') + ' pid=' + $PID) -Encoding UTF8

try {
    Start-Transcript -Path $logPath -Append | Out-Null
} catch {
}

function Write-Step {
    param([string]$Message)
    Write-Host ""
    Write-Host "==== $Message ====" -ForegroundColor Cyan
}

Write-Host "============================================" -ForegroundColor Green
Write-Host " Docker 环境安装（WSL2 + Docker Desktop）" -ForegroundColor Green
Write-Host " 日志: $logPath" -ForegroundColor DarkGray
Write-Host "============================================" -ForegroundColor Green

$os = Get-CimInstance Win32_OperatingSystem
Write-Host ("系统: " + $os.Caption + " Build " + $os.BuildNumber) -ForegroundColor DarkGray
if ($os.BuildNumber -lt 19045) {
    Write-Host "Windows 版本过低，Docker Desktop 需要 Windows 10 2004（Build 19045）及以上。" -ForegroundColor Red
    Set-Content -Path $exitMarker -Value '1' -Encoding UTF8
    exit 1
}

# ---------- 1. WSL2 ----------
Write-Step "1/3 检查并安装 WSL2"
$wslReady = $false
try {
    & wsl --status *> $null
    $wslReady = ($LASTEXITCODE -eq 0)
} catch {
    $wslReady = $false
}

if ($wslReady) {
    Write-Host "WSL 已安装。" -ForegroundColor Green
} else {
    Write-Host "未检测到 WSL，开始安装（不安装 Linux 发行版，Docker Desktop 会自建 docker-desktop 发行版）..." -ForegroundColor Yellow
    & wsl --install --no-distribution
    if ($LASTEXITCODE -ne 0) {
        Write-Host "wsl --install 返回非 0，尝试 --web-download 重试..." -ForegroundColor Yellow
        & wsl --install --no-distribution --web-download
    }
}

Write-Host "设置 WSL 默认版本为 2..." -ForegroundColor Yellow
& wsl --set-default-version 2
if ($LASTEXITCODE -ne 0) {
    Write-Host "设置默认版本失败（可能需重启后生效），继续安装 Docker Desktop。" -ForegroundColor Yellow
}

# ---------- 2. winget ----------
Write-Step "2/3 检查 winget"
$wingetCmd = Get-Command winget -ErrorAction SilentlyContinue
if ($wingetCmd) {
    $wingetExe = $wingetCmd.Source
} else {
    $wingetExe = Join-Path $env:LOCALAPPDATA 'Microsoft\WindowsApps\winget.exe'
}
if (-not (Test-Path $wingetExe)) {
    Write-Host "未找到 winget，请先在 Microsoft Store 安装「应用安装程序」后重试。" -ForegroundColor Red
    Set-Content -Path $exitMarker -Value '1' -Encoding UTF8
    exit 1
}
Write-Host ("winget: " + $wingetExe) -ForegroundColor DarkGray

# ---------- 3. Docker Desktop ----------
Write-Step "3/3 安装 Docker Desktop（下载约 700MB，请耐心等待）"
& $wingetExe install --id Docker.DockerDesktop --exact --silent --accept-package-agreements --accept-source-agreements
$wingetExit = $LASTEXITCODE

$desktopExe = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
Write-Host ""
if (Test-Path $desktopExe) {
    Write-Host "Docker Desktop 安装成功。" -ForegroundColor Green
} elseif ($wingetExit -eq 0) {
    Write-Host "winget 返回成功，但未在默认路径找到 Docker Desktop，请检查安装结果。" -ForegroundColor Yellow
} else {
    Write-Host ("Docker Desktop 安装失败，winget 退出码: " + $wingetExit) -ForegroundColor Red
    Write-Host "可手动下载安装：https://www.docker.com/products/docker-desktop/" -ForegroundColor Yellow
}

# ---------- 重启提示 ----------
$rebootPending = Test-Path 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Component Based Servicing\RebootPending'
Write-Host ""
Write-Host "============================================" -ForegroundColor Green
if ($rebootPending) {
    Write-Host "需要重启系统后 WSL2 才能生效。" -ForegroundColor Yellow
} else {
    Write-Host "安装流程结束。" -ForegroundColor Green
}
Write-Host "重启后请（未提示重启可忽略）：" -ForegroundColor Yellow
Write-Host "  1. 打开 Docker Desktop，接受许可协议并等待引擎启动"
Write-Host "  2. 运行: powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1"
Write-Host "============================================" -ForegroundColor Green

if (Test-Path $desktopExe) {
    Set-Content -Path $exitMarker -Value '0' -Encoding UTF8
} else {
    Set-Content -Path $exitMarker -Value '1' -Encoding UTF8
}

try {
    Stop-Transcript | Out-Null
} catch {
}
