from __future__ import annotations
from dataclasses import dataclass
import httpx
from mila.config import settings

@dataclass
class AIReply:
    text: str

class ProviderError(RuntimeError):
    pass

class OllamaProvider:
    async def ask(self, messages: list[dict[str, str]]) -> AIReply:
        payload = {"model": settings.ollama_model, "messages": messages, "stream": False}
        try:
            async with httpx.AsyncClient(timeout=90) as client:
                response = await client.post(f"{settings.ollama_url.rstrip('/')}/api/chat", json=payload)
                response.raise_for_status()
                data = response.json()
            return AIReply(data.get("message", {}).get("content", "").strip())
        except (httpx.HTTPError, ValueError, KeyError) as exc:
            raise ProviderError("Не удалось связаться с Ollama. Проверь, запущен ли Ollama и загружена ли модель.") from exc

class CloudProvider:
    async def ask(self, messages: list[dict[str, str]]) -> AIReply:
        if not settings.cloud_api_key or not settings.cloud_model:
            raise ProviderError("Облачный ИИ не настроен. Заполни MILA_CLOUD_API_KEY и MILA_CLOUD_MODEL в локальном .env.")
        try:
            async with httpx.AsyncClient(timeout=90) as client:
                response = await client.post(
                    f"{settings.cloud_base_url.rstrip('/')}/chat/completions",
                    json={"model": settings.cloud_model, "messages": messages},
                    headers={"Authorization": f"Bearer {settings.cloud_api_key}"},
                )
                response.raise_for_status()
                data = response.json()
            return AIReply(data["choices"][0]["message"]["content"].strip())
        except (httpx.HTTPError, ValueError, KeyError, IndexError) as exc:
            raise ProviderError("Ошибка запроса к облачному ИИ.") from exc

class HybridProvider:
    """Prefer cloud when configured; fall back to local Ollama on failure."""
    def __init__(self) -> None:
        self.cloud = CloudProvider()
        self.local = OllamaProvider()

    async def ask(self, messages: list[dict[str, str]]) -> AIReply:
        if settings.cloud_api_key and settings.cloud_model:
            try:
                return await self.cloud.ask(messages)
            except ProviderError:
                pass
        return await self.local.ask(messages)

def make_provider(mode: str):
    if mode == "local":
        return OllamaProvider()
    if mode == "cloud":
        return CloudProvider()
    return HybridProvider()
