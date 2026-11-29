<#
.SYNOPSIS
    Start, stop, deploy and uninstall DeBloatTV on Windows.

.DESCRIPTION
    Called by scripts\DeBloatTV.bat (and the one-click Start.bat / Stop.bat /
    Install.bat / Uninstall.bat beside it). Everything is per-user: files live in
    %LOCALAPPDATA%\DeBloatTV, shortcuts in the user's Start Menu and Desktop,
    and the uninstall entry under HKCU. No administrator rights are needed.

.PARAMETER Action
    start | stop | deploy | install | uninstall | tv-install | tv-uninstall | status

.PARAMETER InstallDir
    Install/runtime folder. Defaults to %LOCALAPPDATA%\DeBloatTV.

.PARAMETER SkipShellIntegration
    Skip the Start Menu shortcut, Desktop shortcut and Apps & features entry.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\debloattv.ps1 -Action deploy
#>
[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('start', 'stop', 'deploy', 'install', 'uninstall', 'tv-install', 'tv-uninstall', 'status')]
    [string]$Action = 'status',

    [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'DeBloatTV'),

    [switch]$SkipShellIntegration
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$AppName        = 'DeBloatTV'
$DefaultPort    = 4747
$SourceDir      = Split-Path -Parent $PSScriptRoot

# When this script runs from an installed copy (<InstallDir>\app\scripts), keep
# its runtime files (logs, pid, launcher) in that install folder instead of the
# default %LOCALAPPDATA% location, so custom install folders stay self-contained.
if (-not $PSBoundParameters.ContainsKey('InstallDir')) {
    $parentDir = Split-Path -Parent $SourceDir
    if ((Split-Path -Leaf $SourceDir) -eq 'app' -and (Test-Path -LiteralPath (Join-Path $parentDir 'install.json'))) {
        $InstallDir = $parentDir
    }
}

$DeployedAppDir = Join-Path $InstallDir 'app'
$LogsDir        = Join-Path $InstallDir 'logs'
$LogFile        = Join-Path $LogsDir 'server.log'
$LauncherFile   = Join-Path $InstallDir 'run-server.cmd'
$PidFile        = Join-Path $InstallDir 'debloattv.pid'
$ManifestFile   = Join-Path $InstallDir 'install.json'
$StartMenuDir   = Join-Path $env:APPDATA 'Microsoft\Windows\Start Menu\Programs'
$UninstallKey   = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\DeBloatTV'

# --------------------------------------------------------------------------
# Output helpers
# --------------------------------------------------------------------------

function Write-Step([string]$Message) { Write-Host "  $Message" }
function Write-Ok([string]$Message)   { Write-Host "  $Message" -ForegroundColor Green }
function Write-Warn([string]$Message) { Write-Host "  $Message" -ForegroundColor Yellow }
function Write-Bad([string]$Message)  { Write-Host "  $Message" -ForegroundColor Red }

function Get-FullPath([string]$Path) {
    return [IO.Path]::GetFullPath($Path).TrimEnd('\')
}

# --------------------------------------------------------------------------
# Tool discovery
# --------------------------------------------------------------------------

function Find-Bun {
    $command = Get-Command bun -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }

    $candidates = @()
    if ($env:FREEBUFF_BUN) { $candidates += $env:FREEBUFF_BUN }
    $candidates += @(
        (Join-Path $env:USERPROFILE '.bun\bin\bun.exe'),
        (Join-Path $env:LOCALAPPDATA 'Programs\bun\bun.exe'),
        (Join-Path $env:ProgramFiles 'Bun\bun.exe')
    )

    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) { return $candidate }
    }

    # Bun bundled inside an installed desktop app: <install>\resources\bun\bun.exe. Freebuff
    # Desktop ships one, and a double-clicked .bat does not inherit the FREEBUFF_BUN variable that
    # the app sets for its own terminals, so the user does not have to install Bun separately.
    $roots = @((Join-Path $env:LOCALAPPDATA 'Programs'), $env:ProgramFiles, ${env:ProgramFiles(x86)})
    foreach ($root in $roots) {
        if (-not $root -or -not (Test-Path -LiteralPath $root)) { continue }
        foreach ($app in (Get-ChildItem -Path $root -Directory -ErrorAction SilentlyContinue)) {
            $path = Join-Path $app.FullName 'resources\bun\bun.exe'
            if (Test-Path -LiteralPath $path) { return $path }
        }
    }

    return $null
}

function Get-BunVersion([string]$BunPath) {
    try { return ((& $BunPath --version 2>$null) | Select-Object -First 1).Trim() }
    catch { return $null }
}

function Find-Adb {
    $command = Get-Command adb -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }

    $candidates = @()
    if ($env:ADB_PATH) { $candidates += $env:ADB_PATH }
    if ($env:ANDROID_HOME) { $candidates += (Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe') }
    if ($env:ANDROID_SDK_ROOT) { $candidates += (Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe') }
    if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe') }
    $candidates += @('C:\Android\platform-tools\adb.exe', 'C:\platform-tools\adb.exe')

    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) { return $candidate }
    }
    return $null
}

# --------------------------------------------------------------------------
# Port and health
# --------------------------------------------------------------------------

function Get-AppPort {
    $raw = $env:DEBLOATTV_PORT
    if ($raw -match '^\d+$') {
        $value = [int]$raw
        if ($value -ge 1 -and $value -le 65535) { return $value }
    }
    return $DefaultPort
}

function Get-AppUrl([int]$Port) { return "http://127.0.0.1:$Port" }

function Test-AppUp([int]$Port) {
    try {
        $response = Invoke-WebRequest -Uri "$(Get-AppUrl $Port)/api/info" -UseBasicParsing -TimeoutSec 3
        return ($response.StatusCode -eq 200 -and $response.Content -match '"adb"')
    } catch {
        return $false
    }
}

function Get-PortOwners([int]$Port) {
    $owners = @()
    foreach ($line in (& netstat.exe -ano -p TCP 2>$null)) {
        if ($line -match "TCP\s+\S+:$Port\s+\S+\s+LISTENING\s+(\d+)") {
            $owners += [int]$Matches[1]
        }
    }
    return @($owners | Sort-Object -Unique)
}

# --------------------------------------------------------------------------
# start
# --------------------------------------------------------------------------

function Start-App {
    $bun = Find-Bun
    if (-not $bun) {
        throw ('Bun is not installed. Install it with: powershell -c "irm bun.sh/install.ps1 | iex" then reopen the terminal and try again.' +
            ' A desktop app that bundles Bun (Freebuff Desktop) is also used automatically when it is present.')
    }

    $port = Get-AppPort
    $url = Get-AppUrl $port

    if (Test-AppUp $port) {
        Write-Ok "$AppName is already running at $url"
        Open-Browser $url
        return
    }

    $serverFile = Join-Path $SourceDir 'src\server.ts'
    if (-not (Test-Path -LiteralPath $serverFile)) {
        throw "Cannot find $serverFile. Run scripts\DeBloatTV.bat from a checkout that contains src\ and public\."
    }

    New-Item -ItemType Directory -Force -Path $LogsDir | Out-Null

    # Generated launcher: keeps the server hidden and its output in logs\server.log.
    $launcher = @(
        '@echo off',
        "set `"DEBLOATTV_PORT=$port`"",
        "cd /d `"$SourceDir`"",
        "`"$bun`" run `"$serverFile`" >> `"$LogFile`" 2>&1"
    ) -join "`r`n"
    Set-Content -LiteralPath $LauncherFile -Value $launcher -Encoding ASCII

    $process = Start-Process -FilePath 'cmd.exe' `
        -ArgumentList '/c', ('"' + $LauncherFile + '"') `
        -WindowStyle Hidden -PassThru
    Set-Content -LiteralPath $PidFile -Value $process.Id -Encoding ASCII

    Write-Step "Starting $AppName on port $port (pid $($process.Id))…"
    $ready = $false
    for ($attempt = 0; $attempt -lt 40; $attempt++) {
        Start-Sleep -Milliseconds 500
        if (Test-AppUp $port) { $ready = $true; break }
        if ($process.HasExited) { break }
    }

    if (-not $ready) {
        Write-Bad "$AppName did not answer on $url."
        if (Test-Path -LiteralPath $LogFile) {
            Write-Step 'Last lines of the log:'
            Get-Content -LiteralPath $LogFile -Tail 20 | ForEach-Object { Write-Host "    $_" }
        }
        throw 'Start failed. Fix the problem shown above and try again.'
    }

    Write-Ok "$AppName started at $url (log: $LogFile)"
    Open-Browser $url
}

function Open-Browser([string]$Url) {
    try { Start-Process $Url }
    catch { Write-Warn "Open $Url in your browser (no default browser could be launched)." }
}

# --------------------------------------------------------------------------
# stop
# --------------------------------------------------------------------------

function Stop-App {
    $port = Get-AppPort
    $stopped = @()

    if (Test-Path -LiteralPath $PidFile) {
        $raw = Get-Content -LiteralPath $PidFile -ErrorAction SilentlyContinue | Select-Object -First 1
        $processId = 0
        if ($raw -and [int]::TryParse($raw.Trim(), [ref]$processId)) {
            $process = Get-Process -Id $processId -ErrorAction SilentlyContinue
            # Only kill a process that is still the launcher/server, never a recycled PID.
            if ($process -and ($process.ProcessName -in @('bun', 'cmd', 'node'))) {
                & taskkill.exe /PID $processId /T /F 2>$null | Out-Null
                $stopped += $processId
            }
        }
        Remove-Item -LiteralPath $PidFile -Force -ErrorAction SilentlyContinue
    }

    if ($stopped.Count -eq 0 -and (Test-AppUp $port)) {
        foreach ($owner in (Get-PortOwners $port)) {
            if ($owner -eq $PID) { continue }
            & taskkill.exe /PID $owner /T /F 2>$null | Out-Null
            $stopped += $owner
        }
    }

    Start-Sleep -Milliseconds 800

    if (Test-AppUp $port) {
        throw "Something is still answering on port $port. Stop that process manually, then try again."
    }

    if ($stopped.Count -gt 0) { Write-Ok "$AppName stopped (pid $($stopped -join ', '))." }
    else { Write-Step "$AppName is not running." }
}

# --------------------------------------------------------------------------
# deploy
# --------------------------------------------------------------------------

function Get-AppVersion {
    $packageFile = Join-Path $SourceDir 'package.json'
    try { return (Get-Content -LiteralPath $packageFile -Raw | ConvertFrom-Json).version }
    catch { return '0.0.0' }
}

function Install-AppFiles {
    $sourceFull = Get-FullPath $SourceDir
    $targetFull = Get-FullPath $DeployedAppDir

    if ($sourceFull -eq $targetFull) {
        Write-Step 'Already running from the installed copy; refreshing metadata and shortcuts only.'
        return
    }

    New-Item -ItemType Directory -Force -Path $DeployedAppDir | Out-Null

    # DeBloatTV.bat lives in scripts\, so the folder copy already carries it.
    foreach ($item in @('package.json', 'src', 'public', 'scripts', 'README.md')) {
        $source = Join-Path $SourceDir $item
        if (-not (Test-Path -LiteralPath $source)) { continue }

        $target = Join-Path $DeployedAppDir $item
        if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Recurse -Force }
        Copy-Item -LiteralPath $source -Destination $target -Recurse -Force
    }
}

function New-AppShortcut([string]$Path) {
    $shell = New-Object -ComObject WScript.Shell
    $shortcut = $shell.CreateShortcut($Path)
    $shortcut.TargetPath = Join-Path $DeployedAppDir 'scripts\DeBloatTV.bat'
    $shortcut.Arguments = 'start'
    $shortcut.WorkingDirectory = $DeployedAppDir
    $shortcut.Description = 'DeBloatTV - find and connect ADB devices'
    $shortcut.IconLocation = "$env:SystemRoot\System32\shell32.dll,17"
    $shortcut.Save()
}

function Set-UninstallEntry([string]$Version) {
    New-Item -Path $UninstallKey -Force | Out-Null
    Set-ItemProperty -Path $UninstallKey -Name 'DisplayName' -Value $AppName
    Set-ItemProperty -Path $UninstallKey -Name 'DisplayVersion' -Value $Version
    Set-ItemProperty -Path $UninstallKey -Name 'Publisher' -Value $AppName
    Set-ItemProperty -Path $UninstallKey -Name 'InstallLocation' -Value $InstallDir
    Set-ItemProperty -Path $UninstallKey -Name 'DisplayIcon' -Value "$env:SystemRoot\System32\shell32.dll,17"
    Set-ItemProperty -Path $UninstallKey -Name 'UninstallString' -Value ('"' + (Join-Path $DeployedAppDir 'scripts\DeBloatTV.bat') + '" uninstall')
    New-ItemProperty -Path $UninstallKey -Name 'NoModify' -Value 1 -PropertyType DWord -Force | Out-Null
    New-ItemProperty -Path $UninstallKey -Name 'NoRepair' -Value 1 -PropertyType DWord -Force | Out-Null
}

function Deploy-App {
    Write-Step "Installing $AppName into $InstallDir"

    $bun = Find-Bun
    if (-not $bun) {
        throw 'Bun is required for deployment. Install it with: powershell -c "irm bun.sh/install.ps1 | iex" then try again.'
    }
    $bunVersion = Get-BunVersion $bun
    if ($bunVersion) { Write-Ok "Bun: $bun ($bunVersion)" } else { Write-Ok "Bun: $bun" }

    $adb = Find-Adb
    if ($adb) { Write-Ok "adb: $adb" }
    else { Write-Warn 'adb: not found. Install Android platform-tools or set ADB_PATH before connecting to devices.' }

    New-Item -ItemType Directory -Force -Path $InstallDir, $LogsDir | Out-Null
    Install-AppFiles

    $version = Get-AppVersion
    [pscustomobject]@{
        app         = $AppName
        version     = $version
        installedAt = (Get-Date).ToString('o')
        source      = $SourceDir
        port        = (Get-AppPort)
        bun         = $bun
        adb         = $adb
    } | ConvertTo-Json | Set-Content -LiteralPath $ManifestFile -Encoding ASCII

    if ($SkipShellIntegration) {
        Write-Step 'Shell integration skipped (no shortcuts, no Apps & features entry).'
    } else {
        New-AppShortcut (Join-Path $StartMenuDir "$AppName.lnk")
        New-AppShortcut (Join-Path ([Environment]::GetFolderPath('Desktop')) "$AppName.lnk")
        Set-UninstallEntry $version
        Write-Ok 'Created the Start Menu shortcut, desktop shortcut and Apps & features entry.'
    }

    Write-Ok "$AppName $version deployed."
    Write-Step "Start it with `"$(Join-Path $DeployedAppDir 'scripts\DeBloatTV.bat')`" start, or the new shortcut."
}

# --------------------------------------------------------------------------
# the TV app (adb)
# --------------------------------------------------------------------------

function Get-TvDevices {
    $adb = Find-Adb
    if (-not $adb) { return @() }

    $lines = & $adb devices 2>$null
    $found = @()
    foreach ($line in ($lines | Select-Object -Skip 1)) {
        if ($line -match '^(\S+)\s+device$') { $found += $Matches[1] }
    }
    return $found
}

function Install-TvApp {
    $adb = Find-Adb
    if (-not $adb) {
        Write-Warn 'adb: not found, so the TV app was not installed. Install Android platform-tools or set ADB_PATH.'
        return
    }

    $devices = @(Get-TvDevices)
    if ($devices.Count -eq 0) {
        Write-Warn 'No TV is attached over adb, so the TV app was not installed. Run "adb connect <tv-ip>:5555" and try scripts\Install.bat again.'
        return
    }

    $distDir = Join-Path $SourceDir 'android\dist'
    $apk = Get-ChildItem -Path $distDir -Filter 'DebloatTV-*-universal.apk' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $apk) {
        Write-Warn "No built APK in $distDir. Build one first: powershell -File android\build.ps1 -Release -Version X.Y.Z -VersionCode N"
        return
    }

    foreach ($device in $devices) {
        Write-Step "Installing $($apk.Name) on $device"
        & $adb -s $device install -r $apk.FullName
        if ($LASTEXITCODE -eq 0) { Write-Ok "Installed on $device" }
        else { Write-Bad "Install failed on $device (adb exit $LASTEXITCODE)" }
    }
}

function Uninstall-TvApp {
    $adb = Find-Adb
    if (-not $adb) {
        Write-Warn 'adb: not found, so the TV app was left installed. Install Android platform-tools or set ADB_PATH.'
        return
    }

    $devices = @(Get-TvDevices)
    if ($devices.Count -eq 0) {
        Write-Warn 'No TV is attached over adb, so the TV app was left installed.'
        return
    }

    foreach ($device in $devices) {
        Write-Step "Removing com.debloattv.app from $device"
        & $adb -s $device uninstall com.debloattv.app
        if ($LASTEXITCODE -eq 0) { Write-Ok "Removed from $device" }
        else { Write-Warn "Nothing to remove on $device, or the firmware refused (adb exit $LASTEXITCODE)" }
    }
}

# --------------------------------------------------------------------------
# uninstall
# --------------------------------------------------------------------------

function Uninstall-App {
    Write-Step "Removing $AppName"
    Stop-App

    foreach ($link in @(
        (Join-Path ([Environment]::GetFolderPath('Desktop')) "$AppName.lnk"),
        (Join-Path $StartMenuDir "$AppName.lnk")
    )) {
        if (Test-Path -LiteralPath $link) {
            Remove-Item -LiteralPath $link -Force
            Write-Step "Removed $link"
        }
    }

    if (Test-Path -Path $UninstallKey) {
        Remove-Item -Path $UninstallKey -Recurse -Force
        Write-Step 'Removed the Apps & features entry.'
    }

    $sourceFull = Get-FullPath $SourceDir
    $installFull = Get-FullPath $InstallDir
    $deployedFull = Get-FullPath $DeployedAppDir

    if ($sourceFull -eq $deployedFull) {
        # Running from the installed copy: Windows locks these files, so delete after exit.
        $command = 'timeout /t 2 /nobreak >nul & rmdir /s /q "' + $installFull + '" 2>nul & timeout /t 2 /nobreak >nul & rmdir /s /q "' + $installFull + '" 2>nul'
        Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', $command -WindowStyle Hidden
        Write-Ok 'Installed files will be removed in a moment.'
        return
    }

    if (Test-Path -LiteralPath $InstallDir) {
        if ($sourceFull.StartsWith($installFull + '\', [StringComparison]::OrdinalIgnoreCase)) {
            throw "This copy of $AppName lives inside $InstallDir. Move it somewhere else, then uninstall again."
        }
        Remove-Item -LiteralPath $InstallDir -Recurse -Force
        Write-Ok "Removed $InstallDir"
    }

    Write-Ok "$AppName uninstalled. Bun and Android platform-tools were left installed."
}

# --------------------------------------------------------------------------
# status
# --------------------------------------------------------------------------

function Show-Status {
    $port = Get-AppPort
    $bun = Find-Bun
    $adb = Find-Adb
    $running = Test-AppUp $port

    Write-Host ''
    Write-Host "  $AppName" -ForegroundColor Cyan
    Write-Host '  ----------------------------------------------------------'
    Write-Step ("Running:        " + $(if ($running) { "yes - $(Get-AppUrl $port)" } else { 'no' }))
    Write-Step "Port:           $port"
    Write-Step "Source folder:  $SourceDir"
    Write-Step "Install folder: $InstallDir"
    Write-Step ("Installed:      " + $(if (Test-Path -LiteralPath $ManifestFile) { 'yes' } else { 'no' }))
    Write-Step ("Bun:            " + $(if ($bun) { $bun } else { 'not found' }))
    Write-Step ("adb:            " + $(if ($adb) { $adb } else { 'not found' }))
    Write-Host ''
}

# --------------------------------------------------------------------------
# Dispatch
# --------------------------------------------------------------------------

try {
    switch ($Action) {
        'start'        { Start-App }
        'stop'         { Stop-App }
        'deploy'       { Deploy-App }
        'install'      { Deploy-App; Install-TvApp }
        'uninstall'    { Uninstall-TvApp; Uninstall-App }
        'tv-install'   { Install-TvApp }
        'tv-uninstall' { Uninstall-TvApp }
        default        { Show-Status }
    }
} catch {
    Write-Host ''
    Write-Bad $_.Exception.Message
    Write-Host ''
    exit 1
}
