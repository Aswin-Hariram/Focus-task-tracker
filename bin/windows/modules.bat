@echo off
setlocal
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0modules.ps1" %*
set "FOCUS_EXIT=%errorlevel%"
if "%~1"=="" pause
exit /b %FOCUS_EXIT%
