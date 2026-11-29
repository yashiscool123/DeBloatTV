param(
    [switch]$Install,
    [switch]$Release,
    [string]$Version = "1.0.0",
    [int]$VersionCode = 2
)

$ErrorActionPreference = "Stop"

$Proj = $PSScriptRoot
$Sdk  = Join-Path $env:LOCALAPPDATA "Android\Sdk"
$Bt   = Join-Path $Sdk "build-tools\36.0.0"
$Jar  = Join-Path $Sdk "platforms\android-34\android.jar"
$Jdk  = "C:\Program Files\Android\openjdk\jdk-21.0.8"
$Out  = Join-Path $Proj "build"
$Dist = Join-Path $Proj "dist"

if (-not (Test-Path $Jar)) { throw "android.jar not found: $Jar" }
if (-not (Test-Path $Jdk)) { throw "JDK 21 not found: $Jdk" }
$env:JAVA_HOME = $Jdk

Write-Host "== artwork =="
& (Join-Path $Proj "make-icons.ps1")

if (Test-Path $Out) { Remove-Item -Recurse -Force $Out }
New-Item -ItemType Directory $Out | Out-Null
New-Item -ItemType Directory (Join-Path $Out "gen") | Out-Null
New-Item -ItemType Directory (Join-Path $Out "classes") | Out-Null
New-Item -ItemType Directory (Join-Path $Out "dex") | Out-Null
if (-not (Test-Path $Dist)) { New-Item -ItemType Directory $Dist | Out-Null }

$suffix = if ($Release) { "release" } else { "debug" }
$apkName = if ($Release) { "DebloatTV-$Version-universal.apk" } else { "DebloatTV.apk" }
$apkPath = if ($Release) { Join-Path $Dist $apkName } else { Join-Path $Proj $apkName }

# ---------------------------------------------------------------- resources
Write-Host "aapt2: compiling resources"
& (Join-Path $Bt "aapt2.exe") compile --dir (Join-Path $Proj "res") -o (Join-Path $Out "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "aapt2: linking"
& (Join-Path $Bt "aapt2.exe") link -o (Join-Path $Out "app-unsigned.apk") `
    -I $Jar `
    --manifest (Join-Path $Proj "AndroidManifest.xml") `
    --min-sdk-version 21 --target-sdk-version 34 `
    --version-code $VersionCode --version-name $Version `
    --java (Join-Path $Out "gen") `
    -R (Join-Path $Out "res.zip") --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# ---------------------------------------------------------------- java
Write-Host "javac: compiling"
$sources = @()
$sources += (Get-ChildItem -Recurse (Join-Path $Proj "java") -Filter *.java | ForEach-Object { $_.FullName })
$sources += (Get-ChildItem -Recurse (Join-Path $Out "gen") -Filter *.java | ForEach-Object { $_.FullName })
& (Join-Path $Jdk "bin\javac.exe") -source 8 -target 8 -bootclasspath $Jar `
    -d (Join-Path $Out "classes") $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# ---------------------------------------------------------------- dex
Write-Host "d8: dexing"
# One jar instead of hundreds of class paths: the class list outgrows the Windows command line.
$classesJar = Join-Path $Out "classes.jar"
& (Join-Path $Jdk "bin\jar.exe") cf $classesJar -C (Join-Path $Out "classes") .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
& (Join-Path $Bt "d8.bat") --lib $Jar --min-api 21 --output (Join-Path $Out "dex") $classesJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# ---------------------------------------------------------------- package
Write-Host "packaging classes.dex"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Join-Path $Out "app-unsigned.apk"), "Update")
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,
    (Join-Path $Out "dex\classes.dex"), "classes.dex") | Out-Null
$zip.Dispose()

# ---------------------------------------------------------------- bundled wallpapers
# The project keeps the sample wallpapers outside android/ (and out of git); they are packaged
# here at build time, so a fresh clone simply builds an APK without them instead of failing.
$wallpaperSrc = Join-Path (Split-Path $Proj -Parent) "Wallpapers"
if (Test-Path $wallpaperSrc) {
    $images = @(Get-ChildItem $wallpaperSrc -File |
        Where-Object { $_.Extension -match '^\.(jpg|jpeg|png|webp)$' })
    if ($images.Count -gt 0) {
        Write-Host "assets: bundling $($images.Count) wallpapers"
        $assetZip = [System.IO.Compression.ZipFile]::Open((Join-Path $Out "app-unsigned.apk"), "Update")
        foreach ($image in $images) {
            $entry = $assetZip.CreateEntry("assets/wallpapers/$($image.Name)",
                [System.IO.Compression.CompressionLevel]::Optimal)
            $target = $entry.Open()
            $source = [System.IO.File]::OpenRead($image.FullName)
            try { $source.CopyTo($target) } finally { $source.Dispose(); $target.Dispose() }
        }
        $assetZip.Dispose()
    }
}

& (Join-Path $Bt "zipalign.exe") -f 4 (Join-Path $Out "app-unsigned.apk") (Join-Path $Out "app-aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# ---------------------------------------------------------------- signing
if ($Release) {
    $ks = Join-Path $Proj "release.keystore"
    $passFile = Join-Path $Proj "release-keystore.txt"
    if (-not (Test-Path $passFile)) {
        $alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        $chars = 1..28 | ForEach-Object { $alphabet[(Get-Random -Maximum $alphabet.Length)] }
        Set-Content -Path $passFile -Value (-join $chars) -Encoding ASCII -NoNewline
    }
    $storePass = (Get-Content -Path $passFile -Raw).Trim()
    $alias = "debloattv"
    if (-not (Test-Path $ks)) {
        Write-Host "keytool: creating release keystore"
        & (Join-Path $Jdk "bin\keytool.exe") -genkeypair -v -keystore $ks -storepass $storePass `
            -keypass $storePass -alias $alias -keyalg RSA -keysize 4096 -validity 10950 `
            -dname "CN=DebloatTV, O=DebloatTV, C=US" | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
    }
} else {
    $ks = Join-Path $Proj "debug.keystore"
    $storePass = "android"
    $alias = "androiddebugkey"
    if (-not (Test-Path $ks)) {
        Write-Host "keytool: creating debug keystore"
        & (Join-Path $Jdk "bin\keytool.exe") -genkeypair -v -keystore $ks -storepass android `
            -keypass android -alias $alias -keyalg RSA -keysize 2048 -validity 10000 `
            -dname "CN=Android Debug,O=Android,C=US" | Out-Null
    }
}

Write-Host "apksigner: signing ($suffix)"
& (Join-Path $Bt "apksigner.bat") sign --ks $ks --ks-pass "pass:$storePass" `
    --key-pass "pass:$storePass" --out $apkPath (Join-Path $Out "app-aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& (Join-Path $Bt "apksigner.bat") verify $apkPath | Out-Null
if ($LASTEXITCODE -ne 0) { throw "signature verification failed" }

# ---------------------------------------------------------------- report
$hash = (Get-FileHash -Algorithm SHA256 $apkPath).Hash.ToLower()
$size = (Get-Item $apkPath).Length
$archive = [System.IO.Compression.ZipFile]::OpenRead($apkPath)
$native = @($archive.Entries | Where-Object { $_.FullName -like "lib/*" }).Count
$archive.Dispose()
Remove-Item -Path "$apkPath.idsig" -ErrorAction SilentlyContinue

Write-Host ""
Write-Host "package : com.debloattv.app"
Write-Host "version : $Version ($VersionCode)"
Write-Host "abi     : $(if ($native -eq 0) { 'universal - no native libraries, runs on every ABI' } else { "$native native libraries" })"
Write-Host "minSdk  : 21 (Android 5.0)   target: 34"
Write-Host "size    : $([math]::Round($size / 1KB, 1)) KB"
Write-Host "sha256  : $hash"
Write-Host "built   : $apkPath"

if ($Release) {
    $notes = @"
DebloatTV $Version (versionCode $VersionCode)
Built: $(Get-Date -Format "yyyy-MM-dd HH:mm:ss")

Package : com.debloattv.app
Min SDK : 21 (Android 5.0)  Target SDK: 34
ABIs    : universal (no native code)
Size    : $([math]::Round($size / 1KB, 1)) KB
SHA-256 : $hash

Modules
  - Capability gating: the app detects what the firmware can do (Fire OS 5: no package control,
    no Home takeover) and disables those controls with an explanation instead of attempting them.
    Android TV / Google TV keep every feature.
  - Home theme: background colour, accent colour, wallpaper and name, with automatic light/dark
    text contrast. Gradients take 2-5 colours, each with its own percentage position, and eight
    directions.
  - Launcher: an Amazon-style left rail (Home / Apps / Tools, clock, weather, sinkhole state) and an
    Apple-TV-style hero banner that follows focus through your apps, with the app shelf, an app grid
    and the tools one press away. One tile per app is moved between the shelf and the grid, and each
    icon, label and banner tint is read once per app. Opens itself after every restart unless the
    checkbox on the landing screen is turned off. Registers for CATEGORY_HOME: Android TV and Google
    TV offer it as the system Home; Fire OS 5 ignores third-party Home apps entirely.
  - Glass and contrast: glass rail, tiles and stat cards with a focus ring, in Auto (smoked or
    frosted by surface), Smoke and Milky finishes; every text colour is checked against the WCAG
    contrast ratio of the surface it sits on (including a wallpaper's harmonised tone, the glass
    fill and the hero banner's own wash), so light themes, milk glass and bright photos stay
    legible. Icons are decoded once into 96 px bitmaps, the wallpaper is a single cached bitmap, and
    both are recycled when the launcher leaves the screen.
  - System Home and boot: the System section lists the firmware's own settings screens next to
    the Home-app picker and the launcher itself; the stock launcher can be disabled where the
    firmware allows it, and a root-only boot-logo tool backs up, writes and restores the logo
    partition. Fire OS 5 refuses the package control and has no root, and the app says so.
  - Transparency and undo: the wallpaper has its own opacity and can drop the colour layer over it,
    in which case every panel falls back to transparent glass; full settings backups are listed and
    restorable, and a safety copy is written automatically before Save, Reset, profile apply, a Home
    app change, a launcher disable or a boot-logo write.
  - Theme profiles: save the current look, apply another, and export or import it as one .dtvtheme
    package (settings plus the wallpaper picture) through /sdcard/DebloatTV/themes. Ships with the
    Current theme and a Milky Glass profile (white glass on a black wallpaper).
  - Wallpaper folders: the app keeps its pictures in Download/Wallpapers instead of a hidden app
    folder, the picture picker and the rotation-folder picker ask for the access this firmware
    really needs (all-files access on Android TV 11+, the storage permission on Android 6-10),
    browse internal storage, memory cards and USB drives, name the folder the firmware refuses to
    list instead of showing an empty list, and quote the OS error when a copy fails.
  - Diagnostics: telemetry sinkhole state, shell access, real DNS answers for the telemetry domains,
    storage, memory and which catalog packages are installed. Shell access is root first, else a
    loopback-only ADB client: the socket's source address is bound to 127.0.0.1, the TV's LAN
    address is never dialled, a failed attempt closes its socket, and Fire OS's block on
    device-originated ADB is reported as that block instead of a bare timeout.
  - Debloat & telemetry: package disabling via root/self-ADB (verified with pm list packages -d),
    plus a rootless DNS sinkhole that blocks telemetry and ad domains for every app.
  - Speedup & storage: clear log buffers, stop background apps, disable/restore animations,
    trim caches / filesystem where permitted, scan and bulk-delete installers, backups,
    app caches and downloads.
  - Restore: re-enable everything this app disabled and restore animation scales.

Runs on Fire TV (Fire OS 5+), Android TV and Google TV.
Nothing is ever uninstalled; every action is re-runnable.
"@
    Set-Content -Path (Join-Path $Dist "RELEASE-$Version.txt") -Value $notes -Encoding UTF8
    Set-Content -Path (Join-Path $Dist "$apkName.sha256") -Value "$hash  $apkName" -Encoding ASCII
}

if ($Install) {
    $adb = Join-Path $Sdk "platform-tools\adb.exe"
    Write-Host "installing on the connected device"
    & $adb install -r $apkPath
    if ($LASTEXITCODE -ne 0) { throw "adb install failed" }
}
