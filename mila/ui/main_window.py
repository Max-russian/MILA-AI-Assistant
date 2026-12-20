from __future__ import annotations

import asyncio

from PySide6.QtCore import Qt, QThread, Signal
from PySide6.QtWidgets import (
    QComboBox, QHBoxLayout, QLabel, QLineEdit, QMainWindow,
    QPushButton, QScrollArea, QVBoxLayout, QWidget
)

from mila.core.assistant import Assistant
from mila.core.providers import ProviderError
from mila.voice.input import VoiceInputWorker
from mila.voice.speech import SpeechOutput


class AssistantWorker(QThread):
    succeeded = Signal(str)
    failed = Signal(str)

    def __init__(self, assistant: Assistant, prompt: str) -> None:
        super().__init__()
        self.assistant = assistant
        self.prompt = prompt

    def run(self) -> None:
        try:
            answer = asyncio.run(self.assistant.reply(self.prompt))
            self.succeeded.emit(answer)
        except ProviderError as exc:
            self.failed.emit(str(exc))
        except Exception as exc:
            self.failed.emit(f"Непредвиденная ошибка: {exc}")


class MainWindow(QMainWindow):
    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("MILA — AI Assistant")
        self.resize(1040, 720)
        self.mode = "hybrid"
        self.assistant = Assistant(self.mode)
        self.speech = SpeechOutput()
        self.chat_worker: AssistantWorker | None = None
        self.voice_worker: VoiceInputWorker | None = None
        self._build_ui()

    def _build_ui(self) -> None:
        root = QWidget()
        root.setObjectName("root")
        outer = QVBoxLayout(root)
        outer.setContentsMargins(28, 22, 28, 24)
        outer.setSpacing(16)

        header = QHBoxLayout()
        brand = QVBoxLayout()
        title = QLabel("MILA")
        title.setObjectName("brand")
        subtitle = QLabel("PERSONAL AI COMPANION  •  WINDOWS")
        subtitle.setObjectName("muted")
        brand.addWidget(title)
        brand.addWidget(subtitle)
        header.addLayout(brand)
        header.addStretch()

        self.mode_box = QComboBox()
        self.mode_box.addItem("Гибридный режим", "hybrid")
        self.mode_box.addItem("Локальный ИИ", "local")
        self.mode_box.addItem("Облачный ИИ", "cloud")
        self.mode_box.currentIndexChanged.connect(self._change_mode)
        header.addWidget(self.mode_box)
        outer.addLayout(header)

        hero = QVBoxLayout()
        hero.setAlignment(Qt.AlignmentFlag.AlignHCenter)
        orb = QLabel("M")
        orb.setObjectName("orb")
        orb.setAlignment(Qt.AlignmentFlag.AlignCenter)
        orb.setFixedSize(104, 104)
        hero.addWidget(orb, alignment=Qt.AlignmentFlag.AlignHCenter)
        hello = QLabel("Я MILA. Рада тебя видеть.")
        hello.setObjectName("hello")
        hero.addWidget(hello, alignment=Qt.AlignmentFlag.AlignHCenter)
        hint = QLabel("Напиши сообщение или нажми «Говорить» и произнеси фразу.")
        hint.setObjectName("muted")
        hero.addWidget(hint, alignment=Qt.AlignmentFlag.AlignHCenter)
        outer.addLayout(hero)

        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setObjectName("chatScroll")
        self.chat_content = QWidget()
        self.chat_layout = QVBoxLayout(self.chat_content)
        self.chat_layout.setAlignment(Qt.AlignmentFlag.AlignTop)
        self.chat_layout.setSpacing(12)
        self.scroll.setWidget(self.chat_content)
        outer.addWidget(self.scroll, 1)

        composer = QHBoxLayout()
        self.input = QLineEdit()
        self.input.setPlaceholderText("Напиши сообщение MILA…")
        self.input.returnPressed.connect(self._send)
        self.voice_button = QPushButton("🎙 Говорить")
        self.voice_button.clicked.connect(self._start_listening)
        self.send_button = QPushButton("Отправить")
        self.send_button.setObjectName("send")
        self.send_button.clicked.connect(self._send)
        composer.addWidget(self.input, 1)
        composer.addWidget(self.voice_button)
        composer.addWidget(self.send_button)
        outer.addLayout(composer)

        self.status = QLabel("Готова к работе")
        self.status.setObjectName("muted")
        outer.addWidget(self.status)
        self.setCentralWidget(root)
        self.setStyleSheet("""
            QWidget#root { background:#0b1019; color:#edf3ff; font-family:Segoe UI; }
            QLabel#brand { color:#f2f6ff; font-size:30px; font-weight:700; letter-spacing:5px; }
            QLabel#muted { color:#8492a8; font-size:11px; }
            QLabel#orb { background:#142d46; color:#8ce7ff; border:2px solid #347fa6; border-radius:52px; font-size:42px; }
            QLabel#hello { color:#eaf5ff; font-size:19px; font-weight:600; padding-top:8px; }
            QScrollArea#chatScroll { background:#101827; border:1px solid #1d2b40; border-radius:14px; }
            QLineEdit { background:#121d2c; border:1px solid #263a52; border-radius:10px; padding:14px; color:white; font-size:14px; }
            QComboBox { background:#121d2c; border:1px solid #263a52; border-radius:8px; padding:9px; color:white; }
            QPushButton { background:#1b2c40; border:1px solid #34516e; border-radius:9px; padding:12px 18px; color:#eaf5ff; }
            QPushButton#send { background:#17658a; border-color:#278bb4; font-weight:600; }
            QPushButton:disabled { color:#6f7d90; background:#172131; }
        """)

    def _append_message(self, who: str, message: str) -> None:
        label = QLabel(f"{who}\n{message}")
        label.setWordWrap(True)
        label.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        label.setStyleSheet(
            "background:#172438;border:1px solid #263a52;border-radius:10px;"
            "padding:12px;color:#e7f1ff;font-size:13px;"
        )
        self.chat_layout.addWidget(label)
        self.scroll.verticalScrollBar().setValue(self.scroll.verticalScrollBar().maximum())

    def _change_mode(self) -> None:
        if self.chat_worker and self.chat_worker.isRunning():
            return
        self.mode = str(self.mode_box.currentData())
        self.assistant = Assistant(self.mode)
        self.status.setText(f"Режим: {self.mode_box.currentText()}")

    def _set_chat_busy(self, busy: bool) -> None:
        self.send_button.setEnabled(not busy)
        self.input.setEnabled(not busy)
        self.mode_box.setEnabled(not busy)

    def _send(self) -> None:
        prompt = self.input.text().strip()
        if not prompt or (self.chat_worker and self.chat_worker.isRunning()):
            return
        self.input.clear()
        self._append_message("ТЫ", prompt)
        self._set_chat_busy(True)
        self.status.setText("MILA думает…")

        worker = AssistantWorker(self.assistant, prompt)
        self.chat_worker = worker
        worker.succeeded.connect(self._on_answer)
        worker.failed.connect(self._on_answer_error)
        worker.finished.connect(self._on_chat_finished)
        worker.start()

    def _on_answer(self, answer: str) -> None:
        self._append_message("MILA", answer)
        self.status.setText("Готова к работе")
        self.speech.speak(answer)

    def _on_answer_error(self, message: str) -> None:
        self._append_message("MILA", message)
        self.status.setText("Проверь подключение ИИ или настройки модели")

    def _on_chat_finished(self) -> None:
        self._set_chat_busy(False)
        self.chat_worker = None

    def _start_listening(self) -> None:
        if self.voice_worker and self.voice_worker.isRunning():
            return
        if self.chat_worker and self.chat_worker.isRunning():
            return
        self.voice_button.setEnabled(False)
        self.status.setText("Подготавливаю микрофон…")
        worker = VoiceInputWorker()
        self.voice_worker = worker
        worker.status.connect(self.status.setText)
        worker.recognized.connect(self._on_voice_recognized)
        worker.failed.connect(self._on_voice_error)
        worker.finished.connect(self._on_voice_finished)
        worker.start()

    def _on_voice_recognized(self, recognized_text: str) -> None:
        self._append_message("ТЫ (ГОЛОС)", recognized_text)
        self.input.setText(recognized_text)
        self._send()

    def _on_voice_error(self, message: str) -> None:
        self._append_message("МИКРОФОН", message)
        self.status.setText("Голосовой ввод не запущен")

    def _on_voice_finished(self) -> None:
        self.voice_button.setEnabled(True)
        self.voice_worker = None
