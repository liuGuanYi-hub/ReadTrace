@echo off
chcp 65001 >nul
setlocal EnableExtensions

cd /d "%~dp0"

set "AVD_NAME=Medium_Phone"
set "PKG=com.example.readtrace"
set "MAIN_ACTIVITY=com.example.readtrace/.MainActivity"
set "APK_PATH=%~dp0app\build\outputs\apk\debug\app-debug.apk"
set "FORCE_BUILD=0"
if /I "%~1"=="--build" set "FORCE_BUILD=1"

:: 自动识别 Android SDK 目录（优先读取 local.properties）
set "SDK_DIR="
if exist "%~dp0local.properties" (
    for /f "usebackq tokens=1,* delims==" %%A in ("%~dp0local.properties") do (
        if /I "%%A"=="sdk.dir" set "SDK_DIR=%%B"
    )
)
if defined SDK_DIR (
    set "SDK_DIR=%SDK_DIR:\\=\%"
    set "SDK_DIR=%SDK_DIR:\:=:%"
)
if not defined SDK_DIR set "SDK_DIR=F:\Android\sdk"

if not defined ANDROID_AVD_HOME (
    if exist "D:\android-avd" set "ANDROID_AVD_HOME=D:\android-avd"
)

set "ADB=%SDK_DIR%\platform-tools\adb.exe"
set "EMULATOR=%SDK_DIR%\emulator\emulator.exe"

echo ========================================
echo   阅痕 ReadTrace · 一键启动
echo ========================================
echo.

if not exist "%ADB%" (
    echo [错误] 未找到 adb：%ADB%
    echo 请检查 local.properties 中的 sdk.dir 配置。
    pause
    exit /b 1
)

:: 1. 如无 APK 或指定 --build，则先构建 debug 包
if "%FORCE_BUILD%"=="1" goto :DO_BUILD
if not exist "%APK_PATH%" goto :DO_BUILD
goto :CHECK_DEVICE

:DO_BUILD
echo [构建] 正在编译 Debug APK...
call "%~dp0gradlew.bat" :app:assembleDebug --console=plain
if errorlevel 1 (
    echo [错误] 构建失败，请查看上方日志。
    pause
    exit /b 1
)
goto :CHECK_DEVICE

:CHECK_DEVICE
echo [1/3] 检查已连接的模拟器 / 真机...
"%ADB%" start-server >nul 2>&1
set "DEVICE="
for /f "skip=1 tokens=1,2" %%A in ('"%ADB%" devices') do (
    if "%%B"=="device" if not defined DEVICE set "DEVICE=%%A"
)

if defined DEVICE (
    echo       已检测到在线设备：%DEVICE%
    goto :INSTALL_APP
)

if not exist "%EMULATOR%" (
    echo [错误] 未检测到在线设备，且未找到模拟器：%EMULATOR%
    pause
    exit /b 1
)

echo [启动] 未检测到在线设备，正在打开模拟器 %AVD_NAME%...
start "" "%EMULATOR%" -avd "%AVD_NAME%" -no-snapshot-save -no-audio

echo       等待设备连接...
"%ADB%" wait-for-device >nul 2>&1

set "TRIES=0"
:WAIT_BOOT
set "BOOT="
for /f "usebackq tokens=1" %%B in (`"%ADB%" shell getprop sys.boot_completed 2^>nul`) do set "BOOT=%%B"
if "%BOOT%"=="1" goto :BOOT_READY
set /a TRIES+=1
if %TRIES% GEQ 90 (
    echo [错误] 模拟器启动超时，请检查模拟器窗口。
    pause
    exit /b 1
)
ping -n 3 127.0.0.1 >nul
goto :WAIT_BOOT

:BOOT_READY
echo       模拟器启动完成！
ping -n 3 127.0.0.1 >nul

:INSTALL_APP
echo [2/3] 正在安装最新 APK...
"%ADB%" install -r "%APK_PATH%"
if errorlevel 1 (
    echo [错误] APK 安装失败，请确认设备已授权调试。
    pause
    exit /b 1
)

echo [3/3] 正在启动阅痕 ReadTrace...
"%ADB%" shell am start -n "%MAIN_ACTIVITY%" >nul
if errorlevel 1 (
    echo [错误] 启动 Activity 失败。
    pause
    exit /b 1
)

echo.
echo [完成] 阅痕 ReadTrace 已在设备上启动！
echo （如需强制重新编译后再启动，可带参数运行：启动阅痕.bat --build）
timeout /t 3 /nobreak >nul 2>&1
exit /b 0
