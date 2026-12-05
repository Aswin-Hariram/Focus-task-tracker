@echo off
setlocal
call "%~dp0bin\windows\focus.bat" %*
exit /b %errorlevel%
