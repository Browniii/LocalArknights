@echo off
rem Does the real CN game take files from this server? Uses a copy of the saves; see tools\send_test.py
title LocalArknights - can the server send files to the game?
cd /d "%~dp0"
set PYTHONUTF8=1
set "JAR=LocalArknights_rootlocation\hypergryph-latest.jar"
"runtime\proxy_venv\Scripts\python.exe" tools\send_test.py --jar "%JAR%"
echo.
pause
