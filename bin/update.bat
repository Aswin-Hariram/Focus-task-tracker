@echo off
setlocal
call "%~dp0windows\update.bat" %*
exit /b %errorlevel%
