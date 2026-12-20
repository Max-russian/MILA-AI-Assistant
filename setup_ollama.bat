@echo off
setlocal
cd /d "%~dp0"
title MILA - Ollama Setup

echo ========================================
echo MILA - Local AI Setup
echo ========================================
echo.

where ollama >nul 2>nul
if errorlevel 1 goto install_ollama

goto download_model

:install_ollama
echo Ollama is not installed or is not in PATH.
echo Opening the official Windows download page...
start "" "https://ollama.com/download/windows"
echo.
echo Install Ollama, wait for it to start, then return here.
pause
where ollama >nul 2>nul
if errorlevel 1 goto ollama_missing

:download_model
echo.
echo Downloading model qwen2.5:3b.
echo This may take a while and needs several gigabytes of free disk space.
ollama pull qwen2.5:3b
if errorlevel 1 goto pull_failed

echo.
echo Checking the local Ollama API...
curl.exe -fsS "http://127.0.0.1:11434/api/tags" >nul
if errorlevel 1 goto api_failed

echo.
echo SUCCESS: Ollama is running and the model has been downloaded.
echo You can now start MILA with run_mila.bat.
pause
exit /b 0

:ollama_missing
echo.
echo Ollama was not detected after installation.
echo Close this window, install Ollama, then open a NEW CMD window.
pause
exit /b 1

:pull_failed
echo.
echo Model download failed. Check your internet connection and try again.
pause
exit /b 1

:api_failed
echo.
echo The model was downloaded, but the Ollama API is not responding.
echo Start Ollama from the Windows Start menu and run this file again.
pause
exit /b 1
