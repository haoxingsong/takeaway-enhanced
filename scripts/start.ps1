<#
.SYNOPSIS
    苍穹外卖增强版 - 一键启动脚本
.DESCRIPTION
    1. 检查 Docker 是否安装、引擎是否运行（未运行则自动拉起 Docker Desktop）
    2. 首次运行自动从 .env.example 生成 .env
    3. 执行 docker compose up -d --build
    4. 轮询 /health，等待应用真正可用后输出访问地址
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1 -NoBuild -NoBrowser
#>
param(
    [switch]$NoBuild,
    [switch]$NoBrowser,
    [int]$TimeoutSeconds = 300
)

# 注意：PowerShell 5.1 会把原生命令写到 stderr 的正常进度（如 docker compose 拉取镜像）
# 当作错误记录，因此这里使用 Continue，并通过 $LASTEXITCODE 显式判断执行结果。
$ErrorActionPreference = 'Continue'
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $scriptDir
Set-Location $root

function Write-Step {
    param([string]$Message)
    Write-Host ""
    Write-Host "[$Message]" -ForegroundColor Cyan
}

Write-Host "============================================" -ForegroundColor Green
Write-Host " 苍穹外卖增强版 - 一键启动" -ForegroundColor Green
Write-Host "============================================" -ForegroundColor Green

# ---------- 1. 定位 Docker ----------
Write-Step "1/5 检查 Docker"
$dockerExe = $null
$desktopExe = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
$dockerBin = Join-Path $env:ProgramFiles 'Docker\Docker\resources\bin\docker.exe'

if (Get-Command docker -ErrorAction SilentlyContinue) {
    $dockerExe = 'docker'
} elseif (Test-Path $dockerBin) {
    $dockerExe = $dockerBin
}

if (-not $dockerExe) {
    Write-Host "未检测到 Docker。" -ForegroundColor Red
    Write-Host "请先以管理员身份执行安装脚本：" -ForegroundColor Yellow
    Write-Host "  powershell -ExecutionPolicy Bypass -File .\scripts\install-docker.ps1" -ForegroundColor Yellow
    exit 1
}

# 确保 docker-credential-desktop 等辅助程序所在目录在 PATH 中
$dockerCmdInfo = Get-Command $dockerExe -ErrorAction SilentlyContinue
if ($dockerCmdInfo) {
    $dockerDir = Split-Path -Parent $dockerCmdInfo.Source
    if ($dockerDir -and ($env:PATH -notlike "*$dockerDir*")) {
        $env:PATH = $dockerDir + ';' + $env:PATH
    }
}

function Test-DockerEngine {
    & $dockerExe info *> $null
    return ($LASTEXITCODE -eq 0)
}

if (-not (Test-DockerEngine)) {
    if (-not (Test-Path $desktopExe)) {
        Write-Host "Docker 引擎未运行，且未找到 Docker Desktop，请手动启动后重试。" -ForegroundColor Red
        exit 1
    }
    Write-Host "Docker 引擎未运行，正在启动 Docker Desktop..." -ForegroundColor Yellow
    Start-Process -FilePath $desktopExe | Out-Null
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
        Start-Sleep -Seconds 3
        if (Test-DockerEngine) {
            $ready = $true
            break
        }
        Write-Host "." -NoNewline
    }
    Write-Host ""
    if (-not $ready) {
        Write-Host "等待 Docker 引擎超时。" -ForegroundColor Red
        Write-Host "如果是首次启动，请在 Docker Desktop 窗口接受许可协议并完成初始化后，重新运行本脚本。" -ForegroundColor Yellow
        exit 1
    }
}
Write-Host ("Docker 版本: " + (& $dockerExe --version)) -ForegroundColor DarkGray

# ---------- 2. 准备 .env ----------
Write-Step "2/5 准备环境变量"
$envFile = Join-Path $root '.env'
$envExample = Join-Path $root '.env.example'
if (-not (Test-Path $envFile)) {
    if (Test-Path $envExample) {
        Copy-Item $envExample $envFile
        Write-Host "已从 .env.example 创建 .env（可按需修改数据库/RabbitMQ 密码）" -ForegroundColor Yellow
    }
} else {
    Write-Host "使用已有 .env" -ForegroundColor DarkGray
}

# ---------- 3. 启动容器 ----------
Write-Step "3/5 构建并启动容器"
$composeArgs = @('compose', 'up', '-d')
if (-not $NoBuild) {
    $composeArgs += '--build'
}
Write-Host ("执行: docker " + ($composeArgs -join ' ')) -ForegroundColor DarkGray
& $dockerExe @composeArgs
if ($LASTEXITCODE -ne 0) {
    Write-Host "容器启动失败，请执行 docker compose logs 查看原因。" -ForegroundColor Red
    exit 1
}

# ---------- 4. 等待健康检查 ----------
Write-Step "4/5 等待应用启动（首次启动需初始化 MySQL，约 1-2 分钟）"
$healthUrl = 'http://localhost:8080/health'
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$healthy = $false
while ((Get-Date) -lt $deadline) {
    try {
        $resp = Invoke-WebRequest -Uri $healthUrl -UseBasicParsing -TimeoutSec 3
        if ($resp.StatusCode -eq 200) {
            $healthy = $true
            break
        }
    } catch {
        # 应用尚未就绪，继续等待
    }
    Start-Sleep -Seconds 5
    Write-Host "." -NoNewline
}
Write-Host ""

if (-not $healthy) {
    Write-Host "应用健康检查超时（${TimeoutSeconds}s）。" -ForegroundColor Red
    Write-Host "排查命令：" -ForegroundColor Yellow
    Write-Host "  docker compose ps" -ForegroundColor Yellow
    Write-Host "  docker compose logs -f app" -ForegroundColor Yellow
    exit 1
}

# ---------- 5. 输出信息 ----------
Write-Step "5/5 启动完成"
& $dockerExe compose ps
Write-Host ""
Write-Host "接口文档:   http://localhost:8080/doc.html" -ForegroundColor Green
Write-Host "健康检查:   http://localhost:8080/health" -ForegroundColor Green
Write-Host "RabbitMQ:   http://localhost:15672  (takeaway / takeaway123)" -ForegroundColor Green
Write-Host "管理员账号: admin / 123456" -ForegroundColor Green
Write-Host "C 端账号:   openid = mock_openid_001" -ForegroundColor Green
Write-Host ""
Write-Host "查看日志: powershell -ExecutionPolicy Bypass -File .\scripts\logs.ps1" -ForegroundColor DarkGray
Write-Host "停止服务: powershell -ExecutionPolicy Bypass -File .\scripts\stop.ps1" -ForegroundColor DarkGray

if (-not $NoBrowser) {
    Start-Process 'http://localhost:8080/doc.html'
}
