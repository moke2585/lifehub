<#
.SYNOPSIS
LifeHub WebStage 真机 Debug 秒级热重载一键脚本（通过 adb reverse + 本地回环静态服务）

.EXAMPLE
.\dev-device.ps1 -Assets "e:\项目资料\__name__\lifehub-plugin-playfun\src\main\assets\plugins\com.lifehub.plugin.playfun" -PluginId "com.lifehub.plugin.playfun"
#>
param(
    [Parameter(Mandatory = $true)]
    [string]$Assets,
    [string]$PluginId = "*",
    [int]$Port = 18421,
    [string]$AdbPath = "E:\app_data\Android\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"
if (-not (Test-Path $AdbPath)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $AdbPath = $cmd.Source } else { throw "未找到 adb.exe，请通过 -AdbPath 指定路径" }
}
$absAssets = (Resolve-Path $Assets).Path
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$serverJs = Join-Path $scriptDir "server.mjs"
$receiver = "com.lifehub.app.debug/com.lifehub.app.render.DebugWebStageReloadReceiver"

Write-Host "[1/4] 检查真机连接并建立 adb reverse tcp:$Port -> tcp:$Port ..." -ForegroundColor Cyan
& $AdbPath reverse "tcp:$Port" "tcp:$Port" | Out-Null

Write-Host "[2/4] 启动本地纯净静态资产服务 (mode=device) ..." -ForegroundColor Cyan
$nodeProc = Start-Process -FilePath "node" `
    -ArgumentList @("`"$serverJs`"", "--assets", "`"$absAssets`"", "--port", "$Port", "--mode", "device") `
    -PassThru -NoNewWindow

Start-Sleep -Milliseconds 600

Write-Host "[3/4] 通知真机宿主开启 WebStage 热重载 (pluginId=$PluginId) ..." -ForegroundColor Cyan
& $AdbPath shell am broadcast -a com.lifehub.app.DEBUG_WEBSTAGE_RELOAD -n $receiver --es url "http://127.0.0.1:$Port" --es pluginId "$PluginId" | Out-Null

Write-Host "[4/4] 已就绪！正在监听 $absAssets\web 文件保存，改完 Ctrl+S 真机 1 秒自动刷新（按 Ctrl+C 退出并恢复离线沙箱）" -ForegroundColor Green

$watchRoot = Join-Path $absAssets "web"
if (-not (Test-Path $watchRoot)) { $watchRoot = $absAssets }

$fsw = New-Object System.IO.FileSystemWatcher
$fsw.Path = $watchRoot
$fsw.IncludeSubdirectories = $true
$fsw.EnableRaisingEvents = $true

$lastTrigger = [DateTime]::MinValue
try {
    while (-not $nodeProc.HasExited) {
        $ev = $fsw.WaitForChanged([System.IO.WatcherChangeTypes]::All, 400)
        if (-not $ev.TimedOut) {
            $now = Get-Date
            if (($now - $lastTrigger).TotalMilliseconds -gt 350) {
                $lastTrigger = $now
                Write-Host "[$(Get-Date -Format 'HH:mm:ss')] 检测到变更: $($ev.Name) -> 刷新真机..." -ForegroundColor Yellow
                & $AdbPath shell am broadcast -a com.lifehub.app.DEBUG_WEBSTAGE_RELOAD -n $receiver --ez trigger true | Out-Null
            }
        }
    }
} finally {
    Write-Host "`n正在清理热重载配置并恢复真机离线沙箱..." -ForegroundColor Cyan
    $fsw.Dispose()
    if (-not $nodeProc.HasExited) { Stop-Process -Id $nodeProc.Id -Force -ErrorAction SilentlyContinue }
    & $AdbPath shell am broadcast -a com.lifehub.app.DEBUG_WEBSTAGE_RELOAD -n $receiver --ez disable true 2>$null | Out-Null
    & $AdbPath reverse --remove "tcp:$Port" 2>$null | Out-Null
    Write-Host "已恢复离线沙箱模式。" -ForegroundColor Green
}
