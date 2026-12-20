@echo off
setlocal
cd /d "%~dp0"
title MILA Assistant

echo ========================================
echo MILA Assistant
echo ========================================
echo.

set "PYTHON_EXE="

where py >nul 2>nul
if not errorlevel 1 goto use_py

where python >nul 2>nul
if not errorlevel 1 goto use_python

echo ERROR: Python was not found.
echo Install Python 3.11 or 3.12 x64 from python.org.
echo During setup, check Add Python to PATH.
pause
exit /b 1

:use_py
py -3 --version >nul 2>nul
if errorlevel 1 goto use_python
set "PYTHON_EXE=py -3"
goto python_found

:use_python
python --version >nul 2>nul
if errorlevel 1 goto no_python
set "PYTHON_EXE=python"
goto python_found

:no_python
echo ERROR: Python was not found.
echo Install Python 3.11 or 3.12 x64 from python.org.
echo During setup, check Add Python to PATH.
pause
exit /b 1

:python_found
if exist ".venv\Scripts\python.exe" goto install_deps
echo [1/3] Creating virtual environment...
%PYTHON_EXE% -m venv .venv
if errorlevel 1 goto setup_failed

:install_deps
echo [2/3] Installing dependencies...
".venv\Scripts\python.exe" -m pip install --upgrade pip
if errorlevel 1 goto setup_failed
".venv\Scripts\python.exe" -m pip install -r requirements.txt
if errorlevel 1 goto setup_failed

echo [3/3] Starting MILA...
".venv\Scripts\python.exe" -m mila
if errorlevel 1 goto app_failed
goto done

:setup_failed
echo.
echo Setup failed. Copy the error above and send it to us.
pause
exit /b 1

:app_failed
echo.
echo MILA stopped with an error. Copy the error above and send it to us.
pause
exit /b 1

:done
endlocal
