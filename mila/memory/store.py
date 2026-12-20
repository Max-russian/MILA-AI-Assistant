from __future__ import annotations
import sqlite3
from pathlib import Path
from mila.config import settings

class MemoryStore:
    def __init__(self, db_path: str | None = None) -> None:
        self.db_path = str(db_path or settings.db_path)
        parent = Path(self.db_path).parent
        if str(parent) != ".":
            parent.mkdir(parents=True, exist_ok=True)
        with self._connect() as conn:
            conn.execute("""CREATE TABLE IF NOT EXISTS messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                role TEXT NOT NULL CHECK(role IN ('user', 'assistant')),
                content TEXT NOT NULL,
                created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            )""")

    def _connect(self):
        return sqlite3.connect(self.db_path)

    def add_message(self, role: str, content: str) -> None:
        if role not in {"user", "assistant"}:
            raise ValueError("Unsupported message role")
        with self._connect() as conn:
            conn.execute("INSERT INTO messages(role, content) VALUES (?, ?)", (role, content))

    def recent_messages(self, limit: int = 12) -> list[dict[str, str]]:
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT role, content FROM messages ORDER BY id DESC LIMIT ?",
                (max(1, min(limit, 50)),),
            ).fetchall()
        return [{"role": role, "content": content} for role, content in reversed(rows)]
