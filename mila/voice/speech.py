from __future__ import annotations
import threading

class SpeechOutput:
    """Optional offline TTS using an installed Windows voice."""
    def __init__(self) -> None:
        self._engine = None
        try:
            import pyttsx3
            self._engine = pyttsx3.init()
            self._select_russian_voice()
            self._engine.setProperty("rate", 178)
        except Exception:
            self._engine = None

    def _select_russian_voice(self) -> None:
        if not self._engine:
            return
        for voice in self._engine.getProperty("voices"):
            details = f"{voice.id} {voice.name}".lower()
            if "ru" in details or "russian" in details or "рус" in details:
                self._engine.setProperty("voice", voice.id)
                break

    def speak(self, text: str) -> bool:
        if not self._engine or not text.strip():
            return False
        def run() -> None:
            try:
                self._engine.say(text)
                self._engine.runAndWait()
            except Exception:
                pass
        threading.Thread(target=run, daemon=True).start()
        return True
