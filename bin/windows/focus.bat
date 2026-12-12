@echo off
setlocal
set "FOCUS_SCRIPT=focus.ps1"
if /i "%~1"=="update" set "FOCUS_SCRIPT=update.ps1"
if /i "%~1"=="modules" set "FOCUS_SCRIPT=modules.ps1"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0%FOCUS_SCRIPT%" %*
set "FOCUS_EXIT=%errorlevel%"
if "%~1"=="" pause
exit /b %FOCUS_EXIT%
