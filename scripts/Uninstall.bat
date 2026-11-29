@echo off
setlocal EnableExtensions
title DeBloatTV - Uninstall
set "ROOT=%~dp0..\"

if not exist "%ROOT%scripts\debloattv.ps1" goto missing

echo.
echo   Uninstalling DeBloatTV
echo   ----------------------------------------------------------
echo   Removes the local install (folder, shortcuts, Apps ^& features entry)
echo   and, if a TV is attached over adb, com.debloattv.app from that TV.
echo   Wallpapers in Download\Wallpapers and app reports are left alone.
echo.
set "CONFIRM="
set /p "CONFIRM=   Type Y to uninstall, anything else cancels: "
if /i not "%CONFIRM%"=="Y" goto cancelled
echo.

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%ROOT%scripts\debloattv.ps1" -Action uninstall
if errorlevel 1 pause
exit /b %ERRORLEVEL%

:cancelled
echo   Cancelled. Nothing was removed.
exit /b 0

:missing
echo.
echo   [ERROR] Keep scriptsNINSTALL.BAT INSIDE A DEBLOATTV CHECKOUT (SCRIPTS AND SRC NEXT TO EACH OTHER).
echo.
pause
exit /b 1
