from __future__ import annotations
from mila.core.providers import make_provider
from mila.memory.store import MemoryStore

SYSTEM_PROMPT = (
    "Ты MILA — дружелюбный, спокойный ИИ-помощник с женским образом общения. "
    "Отвечай по-русски, ясно и по делу. Не утверждай, что выполнила действие "
    "на компьютере, если приложение не подтвердило его выполнение. "
    "Никогда не проси пользователя раскрывать пароли или API-ключи."
)

class Assistant:
    def __init__(self, mode: str = "hybrid") -> None:
        self.provider = make_provider(mode)
        self.memory = MemoryStore()

    async def reply(self, user_text: str) -> str:
        history = self.memory.recent_messages(limit=12)
        messages = [{"role": "system", "content": SYSTEM_PROMPT}, *history,
                    {"role": "user", "content": user_text}]
        result = await self.provider.ask(messages)
        self.memory.add_message("user", user_text)
        self.memory.add_message("assistant", result.text)
        return result.text
