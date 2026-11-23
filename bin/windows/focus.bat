@echo off
setlocal
set "FOCUS_ACTION=%~1"
if not defined FOCUS_ACTION set "FOCUS_ACTION=start"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0focus.ps1" -Action "%FOCUS_ACTION%"
set "FOCUS_EXIT=%ERRORLEVEL%"
if not "%FOCUS_EXIT%"=="0" echo Focus command failed. Run focus.bat install to register background startup.
if "%~1"=="" pause
exit /b %FOCUS_EXIT%