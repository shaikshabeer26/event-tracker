"""Local session persistence for the Windows Desktop client & background notifier.

Stores the active JWT bearer token, user_id, username, api_base_url, and
last_synced_at in the user's private config directory:
- Windows: %LOCALAPPDATA%\\EventTracker\\session.json
- Linux/macOS: ~/.config/event-tracker/session.json (chmod 0600)
"""

from __future__ import annotations

import json
import os
import sys
from pathlib import Path
from typing import Any, Optional


def get_session_path() -> Path:
    env_override = os.getenv("EVENT_TRACKER_SESSION_PATH", "").strip()
    if env_override:
        return Path(env_override)
    if sys.platform == "win32":
        base = os.getenv("LOCALAPPDATA") or os.getenv("APPDATA")
        if base:
            return Path(base) / "EventTracker" / "session.json"
    return Path.home() / ".config" / "event-tracker" / "session.json"


def load_session(path: Optional[Path] = None) -> Optional[dict[str, Any]]:
    target = path or get_session_path()
    if not target.exists():
        return None
    try:
        data = json.loads(target.read_text(encoding="utf-8"))
        if not isinstance(data, dict) or not data.get("token") or not data.get("user_id"):
            return None
        return data
    except (OSError, json.JSONDecodeError):
        return None


def save_session(
    *,
    token: str,
    user_id: str,
    username: str,
    api_base_url: str = "http://127.0.0.1:8000",
    last_synced_at: Optional[str] = None,
    path: Optional[Path] = None,
) -> Path:
    target = path or get_session_path()
    target.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "token": token,
        "user_id": user_id,
        "username": username,
        "api_base_url": api_base_url.rstrip("/"),
        "last_synced_at": last_synced_at,
    }
    target.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    if os.name != "nt":
        try:
            os.chmod(target, 0o600)
        except OSError:
            pass
    return target


def clear_session(path: Optional[Path] = None) -> None:
    target = path or get_session_path()
    try:
        if target.exists():
            target.unlink()
    except OSError:
        pass
