@echo off
setlocal
where.exe pwsh.exe >nul 2>&1
if errorlevel 1 (
    powershell.exe -NoProfile -File "%~dp0Kiwi-ADB.ps1"
) else (
    pwsh.exe -NoProfile -File "%~dp0Kiwi-ADB.ps1"
)
pause
