@echo off
title CourseDeck Local Server
cd /d "%~dp0"
where python >nul 2>nul
if %ERRORLEVEL% EQU 0 (
    python server.py --open %*
) else (
    py -3 server.py --open %*
)
pause
