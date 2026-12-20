@echo off
chcp 65001 >nul
title LocalArknights HTTP Proxy (127.0.0.1:8080)

set "ROOT=%~dp0"
set "MITMDUMP=%ROOT%runtime\proxy_venv\Scripts\mitmdump.exe"
set "SCRIPT=%ROOT%proxy\proxy_redirect.py"

echo ================================================
echo   LocalArknights HTTP Proxy (127.0.0.1:8080)
echo   Redirects *.hypergryph.com -> 127.0.0.1:10029
echo ================================================
echo.
"%MITMDUMP%" --listen-host 127.0.0.1 --listen-port 8080 -s "%SCRIPT%"
pause
