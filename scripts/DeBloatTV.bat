@echo off
setlocal EnableExtensions
title DeBloatTV

set "ROOT=%~dp0..\"
set "SCRIPT=%ROOT%scripts\debloattv.ps1"
set "PS=powershell.exe"

if not exist "%SCRIPT%" (
    echo.
    echo   [ERROR] Missing script: "%SCRIPT%"
    echo   Keep scriptsDeBloatTV.bat inside a DeBloatTV checkout.
    echo.
    pause
    exit /b 1
)

if not "%~1"=="" goto action

:menu
cls
echo.
echo   ==========================================================
echo    DeBloatTV  -  find and connect ADB devices
echo   ==========================================================
echo.
echo    1  Start       Run the app and open it in your browser
echo    2  Stop        Stop the background server
echo    3  Deploy      Install locally (shortcuts + uninstall entry)
echo    4  Uninstall   Remove the local installation
echo.
echo    Q  Quit
echo.
set "CHOICE="
set /p "CHOICE=   Choose 1-4 or Q: "
if not defined CHOICE exit /b 0

if /i "%CHOICE%"=="1" goto run_start
if /i "%CHOICE%"=="2" goto run_stop
if /i "%CHOICE%"=="3" goto run_deploy
if /i "%CHOICE%"=="4" goto run_uninstall
if /i "%CHOICE%"=="Q" exit /b 0
goto menu

:run_start
call :invoke start
goto menu

:run_stop
call :invoke stop
goto menu

:run_deploy
call :invoke deploy
goto menu

:run_uninstall
call :invoke uninstall
goto menu

:invoke
echo.
%PS% -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT%" -Action %~1
set "RC=%ERRORLEVEL%"
echo.
pause
exit /b %RC%

:action
%PS% -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT%" -Action "%~1" %2 %3
if errorlevel 1 pause
exit /b %ERRORLEVEL%
