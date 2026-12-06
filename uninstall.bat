@echo off
call "%~dp0bin\windows\focus.bat" uninstall %*
exit /b %errorlevel%
