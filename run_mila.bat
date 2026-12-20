@echo off
setlocal
cd /d "%~dp0"
title MILA - Launcher

echo ========================================
echo              MILA Assistant
echo ========================================
echo.

rem Find an installed Python interpreter.
set "PYTHON_CMD="
where py >nul 2>nul
if not errorlevel 1 (
    py -3 --version >nul 2>nul
    if not errorlevel 1 set "PYTHON_CMD=py -3"
)

if not defined PYTHON_CMD (
    where python >nul 2>nul
    if not errorlevel 1 (
        python --version >nul 2>nul
        if not errorlevel 1 set "PYTHON_CMD=python"
    )
)

if not defined PYTHON_CMD (
    echo ERROR: Python 3 was not found on this computer.
    echo.
    echo Install the 64-bit version of Python 3.11 or 3.12 from:
    echo https://www.python.org/downloads/windows/
    echo IMPORTANT: enable "Add python.exe to PATH" in the installer.
    echo Then close this window and run run_mila.bat again.
    echo.
    pause
    exit /b 1
)

if not exist ".venv\Scripts\python.exe" (
    echo [1/3] Creating virtual environment...
    %PYTHON_CMD% -m venv .venv
    if errorlevel 1 (
        echo ERROR: Could not create the virtual environment.
        pause
        exit /b 1
    )
)

echo [2/3] Installing/checking dependencies...
".venv\Scripts\python.exe" -m pip install --upgrade pip
if errorlevel 1 (
    echo ERROR: Could not update pip.
    pause
    exit /b 1
)
".venv\Scripts\python.exe" -m pip install -r requirements.txt
if errorlevel 1 (
    echo ERROR: Dependency installation failed. Copy this message and send it to us.
    pause
    exit /b 1
)

echo [3/3] Starting MILA...
".venv\Scripts\python.exe" -m mila
if errorlevel 1 (
    echo.
    echo MILA stopped because of an error. Copy the error above and send it to us.
    pause
)
endlocal
