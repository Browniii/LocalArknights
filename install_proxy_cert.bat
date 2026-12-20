@echo off
chcp 65001 >nul
title Install mitmproxy Root CA Certificate

set "ROOT=%~dp0"
set "CERT=%USERPROFILE%\.mitmproxy\mitmproxy-ca-cert.cer"

if not exist "%CERT%" (
    echo Generating mitmproxy CA certificate...
    "%ROOT%runtime\proxy_venv\Scripts\python.exe" -c "from mitmproxy.certs import CertStore; from pathlib import Path; p = Path.home() / '.mitmproxy'; p.mkdir(parents=True, exist_ok=True); CertStore.from_store(p, 'mitmproxy', 2048)"
)

if not exist "%CERT%" (
    echo [ERROR] Could not find %CERT%
    pause
    exit /b 1
)

echo Installing %CERT% into Current User Trusted Root Certification Authorities...
echo (Click "Yes" if Windows prompts to trust the mitmproxy certificate.)
certutil -user -addstore Root "%CERT%"
if errorlevel 1 (
    echo [ERROR] Certificate installation failed or was cancelled.
) else (
    echo [OK] mitmproxy Root CA installed successfully!
)
pause
