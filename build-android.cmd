@echo off
setlocal
set "ROOT=%~dp0"
if "%ANDROID_HOME%"=="" (
    if exist "%LOCALAPPDATA%\Android\Sdk" (
        set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
    ) else (
        set "ANDROID_HOME=%USERPROFILE%\Android\Sdk"
    )
)
if "%ANDROID_NDK_HOME%"=="" (
    for /f "delims=" %%D in ('dir /b /ad /o-n "%ANDROID_HOME%\ndk" 2^>nul') do (
        set "ANDROID_NDK_HOME=%ANDROID_HOME%\ndk\%%D"
        goto :ndk_found
    )
)
:ndk_found

pushd "%ROOT%rust"
cargo test -p openleaf_core || exit /b 1
cargo build --release -p openleaf_core || exit /b 1
cargo run -p uniffi-bindgen -- generate --library "target\release\openleaf_core.dll" --language kotlin --out-dir "..\android\app\src\main\java" || exit /b 1
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o "..\android\app\src\main\jniLibs" build --release -p openleaf_core || exit /b 1
popd

pushd "%ROOT%android"
call gradlew.bat assembleDebug --no-daemon || exit /b 1
popd

echo Built APK: %ROOT%android\app\build\outputs\apk\debug\app-debug.apk
