@echo off
title DASMO PC Local Drive Server
setlocal

echo ========================================================
echo   DASMO CYBER CAFE - LOCAL PC DRIVE SERVER
echo ========================================================
echo.

where py >nul 2>&1
if %errorlevel%==0 (
    py -3 "%~dp0dasmo_pc_server.py" %*
    goto :done
)

where python >nul 2>&1
if %errorlevel%==0 (
    python "%~dp0dasmo_pc_server.py" %*
    goto :done
)

echo [ERROR] Python 3 is not installed on this PC.
echo Please install Python 3 from https://www.python.org/downloads/
echo (Check "Add Python to PATH" during installation) and double-click this file again.
echo.
pause
exit /b 1

:done
if %errorlevel% neq 0 (
    echo.
    echo Server exited with error code %errorlevel%.
    pause
)
