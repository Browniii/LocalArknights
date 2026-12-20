@echo off
chcp 65001 >nul
title LocalArknights Event / Banner Time-Travel
python "%~dp0set_event_time.py"
pause
