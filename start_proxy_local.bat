@echo off
chcp 65001 >nul
title LocalArknights Transparent Proxy (Arknights.exe)

:: Auto-elevate to Administrator (required for mitmproxy WinDivert local process capture)
net session >nul 2>&1
if %errorlevel% neq 0 (
    echo Requesting Administrator privileges for process-specific traffic capture...
    powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
    exit /b
)

set "ROOT=%~dp0"
set "MITMDUMP=%ROOT%runtime\proxy_venv\Scripts\mitmdump.exe"
set "SCRIPT=%ROOT%proxy\proxy_redirect.py"

echo ==============================================================
echo   LocalArknights Transparent Process Proxy (CN Windows)
echo   Capturing: Arknights.exe, PlatformProcess.exe, QtWebEngineProcess.exe
echo   Redirecting *.hypergryph.com -^> http://127.0.0.1:10029
echo   (Official CDN *.hycdn.cn passes through untouched)
echo ==============================================================
echo.
echo Keep this window open while playing. Press Ctrl+C to stop.
echo.
"%MITMDUMP%" --mode local:Arknights.exe,PlatformProcess.exe,QtWebEngineProcess.exe,msedgewebview2.exe -s "%SCRIPT%"
pause
