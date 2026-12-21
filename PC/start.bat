@echo off
setlocal
cd /d "%~dp0"
title Sonarix PC - setup
set "PYCMD="
for %%V in (3.12 3.11 3.13 3.10) do (
  if not defined PYCMD (
    py -%%V -c "import sys" >nul 2>&1 && set "PYCMD=py -%%V"
  )
)
if not defined PYCMD (
  python -c "import sys; sys.exit(0 if (3,9)<=sys.version_info[:2]<=(3,13) else 1)" >nul 2>&1 && set "PYCMD=python"
)
if not defined PYCMD (
  echo Python pawa jayni. Python 3.12 install korchi winget diye...
  winget install -e --id Python.Python.3.12 --accept-package-agreements --accept-source-agreements
  echo.
  echo Python install hoye gelo. Ei window bondho kore start.bat abar double-click koro.
  pause
  exit /b 1
)
if not exist ".venv\Scripts\python.exe" (
  echo Environment toiri hochche...
  %PYCMD% -m venv .venv
  if errorlevel 1 (
    echo venv toiri hoyni.
    pause
    exit /b 1
  )
)
".venv\Scripts\python.exe" -c "import customtkinter, pyaudiowpatch, numpy, PIL, pycaw" >nul 2>&1
if errorlevel 1 (
  echo Requirements install hochche ^(prothom bar-i, 1-2 minute^)...
  ".venv\Scripts\python.exe" -m pip install --upgrade pip
  ".venv\Scripts\python.exe" -m pip install -r requirements.txt
  if errorlevel 1 (
    echo Install fail korse. Internet check koro.
    pause
    exit /b 1
  )
)
start "" ".venv\Scripts\pythonw.exe" sonarix_server.py
exit /b 0
