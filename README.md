# MILA — Windows AI Assistant

MILA is a modular Windows desktop assistant with a Russian-first interface, optional local/cloud AI providers, voice output, persistent SQLite memory, and guarded desktop actions.

## Requirements
- Windows 10/11 x64
- Python 3.11+
- Optional: Ollama for local inference
- Optional cloud provider API key (never commit secrets)

## Quick start (PowerShell)
```powershell
py -3.11 -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install --upgrade pip
pip install -r requirements.txt
Copy-Item .env.example .env
python -m mila
```

For local AI, install Ollama separately and pull a model suitable for your hardware (for example `qwen2.5:3b`). Cloud mode is optional and requires a provider/key configured in `.env`.

## Safety
MILA does not execute arbitrary shell commands from model output. Desktop actions are restricted to an explicit allowlist and require confirmation in the UI. Never commit your `.env` or API keys.

## Project status
v0.1 foundation: desktop chat UI, local Ollama adapter, optional OpenAI-compatible cloud adapter, SQLite conversation memory, text-to-speech hook, and guarded app-launch actions. Speech recognition and packaging are planned next.

## Run tests
```powershell
python -m pytest
```
