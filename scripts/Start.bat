@echo off
setlocal EnableExtensions
title DeBloatTV - Start
set "ROOT=%~dp0..\"

if not exist "%ROOT%scripts\debloattv.ps1" goto missing

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%ROOT%scripts\debloattv.ps1" -Action start
if errorlevel 1 pause
exit /b %ERRORLEVEL%

:missing
echo.
echo   [ERROR] Keep scriptsStart.bat inside a DeBloatTV checkout (scripts and src next to each other).
echo.
pause
exit /b 1
