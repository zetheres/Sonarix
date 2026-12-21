@echo off
cd /d "%~dp0"
title Sonarix APK builder
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1"
echo.
pause
