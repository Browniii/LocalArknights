@echo off
chcp 65001 >nul
set "GAME_EXE=D:\Hypergryph Launcher\games\Arknights\Arknights.exe"
if not exist "%GAME_EXE%" (
    echo [ERROR] Could not find %GAME_EXE%
    pause
    exit /b 1
)
echo Launching Arknights CN Windows client directly (bypassing official launcher)...
echo Make sure start_server.bat and start_proxy_local.bat are already running!
start "" /D "D:\Hypergryph Launcher\games\Arknights" "%GAME_EXE%"
