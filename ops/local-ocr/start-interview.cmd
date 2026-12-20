@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0start.ps1" -Validation -Interview
if errorlevel 1 (
  echo Check Docker Desktop and D:\RapidOCR\logs. Run stop-interview.cmd before retrying.
  pause
  exit /b 1
)
start "" http://127.0.0.1:3001
start "" http://127.0.0.1:3003
start "" http://127.0.0.1:3002
