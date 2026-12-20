from __future__ import annotations
import subprocess
import sys

# Fixed commands only: no shell and no model-generated command strings.
ALLOWED_APPS = {
    "notepad": ["notepad.exe"],
    "calculator": ["calc.exe"],
    "explorer": ["explorer.exe"],
}

def launch_app(app_name: str) -> tuple[bool, str]:
    command = ALLOWED_APPS.get(app_name.strip().lower())
    if not command:
        return False, "Это приложение отсутствует в списке разрешённых."
    if sys.platform != "win32":
        return False, "Запуск Windows-приложений доступен только в Windows."
    try:
        subprocess.Popen(command, shell=False)
        return True, "Команда запуска приложения отправлена."
    except OSError as exc:
        return False, f"Не удалось запустить приложение: {exc}"
