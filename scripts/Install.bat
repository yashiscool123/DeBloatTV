@echo off
setlocal EnableExtensions
title DeBloatTV - Install
set "ROOT=%~dp0..\"

if not exist "%ROOT%scripts\debloattv.ps1" goto missing

echo.
echo   Installing DeBloatTV
echo   ----------------------------------------------------------
echo   desktop tool : %LOCALAPPDATA%\DeBloatTV, plus shortcuts
echo   TV app       : newest APK in android\dist, if a TV is attached over adb
echo.
echo   The TV must already allow adb: run  adb connect ^<tv-ip^>:5555  first.
echo.

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%ROOT%scripts\debloattv.ps1" -Action install
if errorlevel 1 pause
exit /b %ERRORLEVEL%

:missing
echo.
echo   [ERROR] Keep scriptsInstall.bat inside a DeBloatTV checkout (scripts, src and android next to each other).
echo.
pause
exit /b 1
