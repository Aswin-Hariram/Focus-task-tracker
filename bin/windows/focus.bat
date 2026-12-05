@echo off
setlocal
if /i "%~1"=="update" goto :update
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0focus.ps1" %*
set "FOCUS_EXIT=%errorlevel%"
if "%~1"=="" pause
exit /b %FOCUS_EXIT%

:update
call "%~dp0update.bat" %*
exit /b %errorlevel%
