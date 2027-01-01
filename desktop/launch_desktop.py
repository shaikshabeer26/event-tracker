"""Launch the light-themed Event Registration Tracker Desktop UI.

Uses `pywebview` for a native desktop window with a JS bridge that persists the
active auth session into `desktop/session_store.py` so `windows_notifier.py`
only notifies the currently signed-in user. Falls back to the system browser
if `pywebview` is not installed.
"""

from __future__ import annotations

import os
import sys
import threading
import time
import webbrowser
from typing import Optional

import uvicorn

from desktop import session_store

HOST = os.getenv("EVENT_TRACKER_HOST", "127.0.0.1")
PORT = int(os.getenv("EVENT_TRACKER_PORT", "8000"))
URL = os.getenv("EVENT_TRACKER_URL", f"http://{HOST}:{PORT}/desktop")


class DesktopSessionBridge:
    """Exposed to JS as `window.pywebview.api` when running in pywebview."""

    def save_session(
        self,
        token: str,
        user_id: str,
        username: str,
        api_base_url: str = "",
        last_synced_at: Optional[str] = None,
    ) -> bool:
        session_store.save_session(
            token=token,
            user_id=user_id,
            username=username,
            api_base_url=api_base_url or f"http://{HOST}:{PORT}",
            last_synced_at=last_synced_at,
        )
        return True

    def clear_session(self) -> bool:
        session_store.clear_session()
        return True

    def load_session(self) -> Optional[dict]:
        return session_store.load_session()


def _run_server() -> None:
    uvicorn.run("backend.app.main:app", host=HOST, port=PORT, log_level="warning")


def main() -> None:
    server_thread = threading.Thread(target=_run_server, daemon=True)
    server_thread.start()
    time.sleep(0.8)

    try:
        import webview  # type: ignore[import-not-found]

        webview.create_window(
            "Event Registration Tracker",
            URL,
            width=980,
            height=720,
            background_color="#F8FAFC",
            js_api=DesktopSessionBridge(),
        )
        webview.start()
    except ImportError:
        print(f"pywebview not installed — opening {URL} in your browser.")
        webbrowser.open(URL)
        try:
            while True:
                time.sleep(1)
        except KeyboardInterrupt:
            sys.exit(0)


if __name__ == "__main__":
    main()
