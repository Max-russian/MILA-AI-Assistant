from __future__ import annotations
import os
from dataclasses import dataclass
from dotenv import load_dotenv
load_dotenv()

@dataclass(frozen=True)
class Settings:
    ollama_url: str = os.getenv("MILA_OLLAMA_URL", "http://127.0.0.1:11434")
    ollama_model: str = os.getenv("MILA_OLLAMA_MODEL", "qwen2.5:3b")
    cloud_base_url: str = os.getenv("MILA_CLOUD_BASE_URL", "https://api.openai.com/v1")
    cloud_model: str = os.getenv("MILA_CLOUD_MODEL", "")
    cloud_api_key: str = os.getenv("MILA_CLOUD_API_KEY", "")
    db_path: str = os.getenv("MILA_DB_PATH", "mila_memory.sqlite3")

settings = Settings()
