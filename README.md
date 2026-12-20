# MILA — Windows AI Assistant

MILA is a Russian-first Windows desktop assistant with local/cloud AI providers, SQLite conversation memory, text-to-speech, and optional offline speech recognition.

## Requirements
- Windows 10/11 x64
- Python 3.11+
- Microphone for voice input
- Optional: Ollama for local inference
- Optional cloud provider API key (never commit secrets)

## Quick start
Run `run_mila.bat`. It creates a virtual environment, installs dependencies, and starts MILA.

Or use PowerShell:
```powershell
py -3.11 -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install --upgrade pip
pip install -r requirements.txt
Copy-Item .env.example .env
python -m mila
```

## Offline Russian voice input
MILA uses Vosk for speech recognition. Download the small Russian model:
- Model: [vosk-model-small-ru-0.22](https://alphacephei.com/vosk/models)
- Extract the downloaded archive so this folder exists:
  `models/vosk-model-small-ru-0.22/`
- The folder must contain Vosk model files such as `am`, `conf`, and `graph`.

Start MILA, click **Говорить**, wait for the listening status, then speak. Recognition stops after a short pause or after 15 seconds. No audio is sent to a cloud speech service.

If you store the model elsewhere, set `MILA_VOSK_MODEL` to its full folder path in `.env`.

Windows may ask permission to access the microphone. Also check **Settings → Privacy & security → Microphone** and select the correct Windows input device.

## AI provider setup

### Local AI with Ollama (Windows)
1. Install Ollama from the [official Windows download](https://ollama.com/download/windows).
2. Run `setup_ollama.bat` from the project folder. It downloads the default `qwen2.5:3b` model and checks the local Ollama API.
3. Run `run_mila.bat`.

MILA defaults to `http://127.0.0.1:11434` and model `qwen2.5:3b`. You can override these with `MILA_OLLAMA_URL` and `MILA_OLLAMA_MODEL` in `.env`.

The language model is several gigabytes and is downloaded by Ollama to the PC, not stored in this GitHub repository. Cloud mode is optional and requires a compatible provider, model, base URL, and key configured in `.env`.

## Safety
MILA does not execute arbitrary shell commands from model output. Desktop actions are restricted to an explicit allowlist. Never commit your `.env` or API keys.

## Project status
Voice input is now implemented as an optional offline Vosk feature. The chat request runs in a background Qt thread so the window remains responsive. Wake-word activation and broad Windows control are not implemented yet.

## Tests
```powershell
python -m pytest
```
