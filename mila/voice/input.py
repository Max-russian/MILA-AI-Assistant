from __future__ import annotations

import json
import math
import os
import struct
import time
from pathlib import Path

from PySide6.QtCore import QThread, Signal


class VoiceInputWorker(QThread):
    recognized = Signal(str)
    status = Signal(str)
    failed = Signal(str)

    def run(self) -> None:
        try:
            import sounddevice as sd
            from vosk import KaldiRecognizer, Model, SetLogLevel

            SetLogLevel(-1)
            model_path = Path(
                os.getenv(
                    "MILA_VOSK_MODEL",
                    str(Path(__file__).resolve().parents[2] / "models" / "vosk-model-small-ru-0.22"),
                )
            )
            if not model_path.is_dir():
                raise RuntimeError(
                    "Не найдена русская модель Vosk. Скачай vosk-model-small-ru-0.22, "
                    "распакуй её в папку models рядом с run_mila.bat. "
                    "Инструкция есть в README."
                )

            self.status.emit("Загружаю модель распознавания…")
            model = Model(str(model_path))
            recognizer = KaldiRecognizer(model, 16000)
            self.status.emit("Слушаю… Говори после сигнала готовности.")

            started = time.monotonic()
            last_voice = started
            heard_voice = False
            final_text = ""

            with sd.RawInputStream(
                samplerate=16000,
                blocksize=4000,
                dtype="int16",
                channels=1,
            ) as stream:
                while time.monotonic() - started < 15:
                    data, overflowed = stream.read(4000)
                    if overflowed:
                        self.status.emit("Микрофон перегружен, продолжаю слушать…")

                    samples = struct.unpack("<" + "h" * (len(data) // 2), data)
                    rms = math.sqrt(sum(sample * sample for sample in samples) / max(1, len(samples)))
                    if rms > 450:
                        heard_voice = True
                        last_voice = time.monotonic()

                    if recognizer.AcceptWaveform(bytes(data)):
                        result = json.loads(recognizer.Result())
                        text = result.get("text", "").strip()
                        if text:
                            final_text = (final_text + " " + text).strip()
                    else:
                        partial = json.loads(recognizer.PartialResult()).get("partial", "").strip()
                        if partial:
                            heard_voice = True
                            last_voice = time.monotonic()

                    if heard_voice and time.monotonic() - last_voice > 1.4:
                        break

            tail = json.loads(recognizer.FinalResult()).get("text", "").strip()
            if tail:
                final_text = (final_text + " " + tail).strip()
            if not final_text:
                raise RuntimeError("Не удалось распознать речь. Проверь микрофон и попробуй ещё раз.")
            self.recognized.emit(final_text)
        except Exception as exc:
            self.failed.emit(str(exc))
