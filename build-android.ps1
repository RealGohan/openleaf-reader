param(
    [switch]$SkipApk
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$rustDir = Join-Path $root "rust"
$androidDir = Join-Path $root "android"
$jniLibs = Join-Path $androidDir "app\src\main\jniLibs"
$kotlinOut = Join-Path $androidDir "app\src\main\java"

if (-not $env:ANDROID_HOME) {
    $localSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    $userSdk = Join-Path $env:USERPROFILE "Android\Sdk"
    $env:ANDROID_HOME = if (Test-Path $localSdk) { $localSdk } else { $userSdk }
}
if (-not $env:ANDROID_NDK_HOME) {
    $ndkDir = Get-ChildItem (Join-Path $env:ANDROID_HOME "ndk") | Sort-Object Name -Descending | Select-Object -First 1
    if ($ndkDir) { $env:ANDROID_NDK_HOME = $ndkDir.FullName }
}

Push-Location $rustDir
try {
    cargo test -p openleaf_core
    if ($LASTEXITCODE -ne 0) { throw "cargo test failed" }

    cargo build --release -p openleaf_core
    if ($LASTEXITCODE -ne 0) { throw "cargo build failed" }

    cargo run -p uniffi-bindgen -- generate --library "target\release\openleaf_core.dll" --language kotlin --out-dir $kotlinOut
    if ($LASTEXITCODE -ne 0) { throw "uniffi-bindgen failed" }

    cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o $jniLibs build --release -p openleaf_core
    if ($LASTEXITCODE -ne 0) { throw "cargo ndk failed" }
}
finally {
    Pop-Location
}

if (-not $SkipApk) {
    Push-Location $androidDir
    try {
        $gradleBat = Join-Path $androidDir "gradlew.bat"
        if (Test-Path $gradleBat) {
            & $gradleBat assembleDebug
        } else {
            $cachedGradle = Get-ChildItem "$env:USERPROFILE\.gradle\wrapper\dists\gradle-8.9-bin" -Recurse -Filter "gradle.bat" | Select-Object -First 1
            if (-not $cachedGradle) { throw "Neither gradlew.bat nor cached gradle 8.9 found" }
            & $cachedGradle.FullName assembleDebug
        }
        if ($LASTEXITCODE -ne 0) { throw "Gradle assembleDebug failed" }
    }
    finally {
        Pop-Location
    }
}
