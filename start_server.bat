@echo off
chcp 65001 >nul
title LocalArknights CN Windows Server

set "ROOT=%~dp0"
set "JDK_JAVA=%ROOT%runtime\jdk21\bin\java.exe"
set "MYSQL_BIN=%ROOT%runtime\mysql\bin"
set "MYSQL_INI=%ROOT%runtime\mysql\my.ini"
set "SERVER_DIR=%ROOT%LocalArknights_rootlocation"
set "JAR_FILE=%SERVER_DIR%\hypergryph-latest.jar"

echo ================================================
echo   LocalArknights Server (CN Windows 2.8.01)
echo ================================================

"%MYSQL_BIN%\mysqladmin.exe" -u root -h 127.0.0.1 -P 3306 ping >nul 2>&1
if errorlevel 1 (
    echo [1/2] Starting portable MySQL 8.4 on 127.0.0.1:3306...
    start "LocalArknights-MySQL" /MIN "%MYSQL_BIN%\mysqld.exe" "--defaults-file=%MYSQL_INI%"
    set /a WAIT_COUNT=0
    :wait_mysql
    timeout /t 1 /nobreak >nul
    "%MYSQL_BIN%\mysqladmin.exe" -u root -h 127.0.0.1 -P 3306 ping >nul 2>&1
    if not errorlevel 1 goto mysql_ready
    set /a WAIT_COUNT+=1
    if %WAIT_COUNT% LSS 30 goto wait_mysql
    echo [ERROR] MySQL did not become ready within 30 seconds.
    pause
    exit /b 1
) else (
    echo [1/2] MySQL 8.4 is already running on 127.0.0.1:3306.
)

:mysql_ready
echo [1/2] MySQL 8.4 is ready.
echo [2/2] Starting LocalArknights Server (HTTP: 10029, HTTPS/Alt: 36650)...
echo       Web login/register page: %SERVER_DIR%\login.html
echo.
cd /d "%SERVER_DIR%"
"%JDK_JAVA%" -Dfile.encoding=UTF-8 -jar "%JAR_FILE%"
pause
