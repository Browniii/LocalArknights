@echo off
chcp 65001 >nul
set "ROOT=%~dp0"
set "MYSQL_BIN=%ROOT%runtime\mysql\bin"

echo Shutting down portable MySQL 8.4...
"%MYSQL_BIN%\mysqladmin.exe" -u root -h 127.0.0.1 -P 3306 shutdown
if errorlevel 1 (
    echo MySQL was not running or already stopped.
) else (
    echo MySQL stopped cleanly.
)
pause
