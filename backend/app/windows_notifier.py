"""Interactive Windows Toast reminder poller scoped to the active signed-in user.

Reads the active session from `desktop.session_store` (or an explicit `user_id`),
polls SQLite for that user's non-deleted, unfired reminders where `trigger_at_utc <= now`,
triggers a native Windows Toast notification via `win11toast` with
"Open Registration Link" and "Snooze 10m" buttons, marks `is_fired = 1` unless snoozed,
and triggers a lightweight sync push to the backend when a bearer token is available.
"""

from __future__ import annotations

import logging
import sys
import time
import webbrowser
from pathlib import Path
from typing import Optional

import httpx

from . import db

logger = logging.getLogger(__name__)


def _load_active_session() -> Optional[dict]:
    try:
        from desktop import session_store

        return session_store.load_session()
    except Exception:
        return None


def _sync_after_change(session: Optional[dict]) -> None:
    if not session:
        return
    token = session.get("token")
    api_base = (session.get("api_base_url") or "").rstrip("/")
    if not token or not api_base:
        return
    try:
        with httpx.Client(timeout=5.0) as client:
            client.post(
                f"{api_base}/sync",
                headers={"Authorization": f"Bearer {token}"},
                json={"last_synced_at": session.get("last_synced_at"), "events": [], "reminders": []},
            )
    except Exception as exc:
        logger.debug("Background sync after reminder change skipped: %s", exc)


def _send_windows_toast(
    reminder: dict,
    user_id: str,
    db_path: Optional[Path] = None,
    session: Optional[dict] = None,
) -> bool:
    """Display a toast notification.

    Returns True if the user clicked "Snooze 10m" (keeping is_fired = 0),
    or False otherwise (caller marks is_fired = 1).
    """
    title = reminder.get("event_title", "Upcoming Event")
    platform = reminder.get("platform_name") or "Registration"
    offset = int(reminder.get("offset_minutes") or 0)
    url = reminder.get("registration_url") or ""
    reminder_id = reminder["id"]

    if offset >= 60:
        lead_text = f"starts in {offset // 60}h"
    elif offset > 0:
        lead_text = f"starts in {offset}m"
    else:
        lead_text = "starting now"

    body = f"{platform} · {lead_text}"
    snoozed = False

    if sys.platform == "win32":
        try:
            from win11toast import toast  # type: ignore[import-not-found]

            buttons = []
            if url.startswith("http"):
                buttons.append(
                    {
                        "activationType": "protocol",
                        "arguments": url,
                        "content": "Open Registration Link",
                    }
                )
            buttons.append(
                {
                    "activationType": "background",
                    "arguments": f"snooze:{reminder_id}",
                    "content": "Snooze 10m",
                }
            )

            def _on_click(args: dict) -> None:
                nonlocal snoozed
                action = str(args.get("arguments", ""))
                if action.startswith("snooze:"):
                    snooze_event_reminder(
                        reminder_id,
                        user_id=user_id,
                        minutes=10,
                        db_path=db_path,
                        session=session,
                    )
                    snoozed = True
                elif action.startswith("http"):
                    webbrowser.open(action)

            toast(
                title,
                body,
                app_id="Event Registration Tracker",
                buttons=buttons,
                on_click=_on_click,
            )
            return snoozed
        except ImportError:
            logger.info("win11toast not installed; falling back to log notification.")
        except Exception as exc:
            logger.warning("Windows toast dispatch failed (%s); falling back to log.", exc)

    logger.info(
        "[TOAST user=%s] %s | %s | Open Link: %s | Snooze 10m hook: reminder_id=%s",
        user_id,
        title,
        body,
        url or "(none)",
        reminder_id,
    )
    return snoozed


def snooze_event_reminder(
    reminder_id: str,
    user_id: Optional[str] = None,
    minutes: int = 10,
    db_path: Optional[Path] = None,
    session: Optional[dict] = None,
) -> Optional[str]:
    """Snooze a reminder owned by `user_id` and keep is_fired = 0."""
    active_session = session if session is not None else _load_active_session()
    resolved_user_id = user_id or (active_session.get("user_id") if active_session else None)
    if not resolved_user_id:
        return None
    new_trigger = db.snooze_reminder(
        reminder_id,
        user_id=resolved_user_id,
        minutes=minutes,
        db_path=db_path,
    )
    if new_trigger and active_session:
        _sync_after_change(active_session)
    return new_trigger


def poll_once(
    user_id: Optional[str] = None,
    db_path: Optional[Path] = None,
    session: Optional[dict] = None,
) -> int:
    """Check due unfired reminders for the active user only, notify, and mark fired."""
    active_session = session if session is not None else _load_active_session()
    resolved_user_id = user_id or (active_session.get("user_id") if active_session else None)
    if not resolved_user_id:
        logger.debug("No signed-in user session; skipping reminder poll.")
        return 0

    due = db.get_pending_reminders(
        user_id=resolved_user_id,
        within_minutes=0,
        include_overdue=True,
        db_path=db_path,
    )
    dispatched = 0
    for reminder in due:
        was_snoozed = _send_windows_toast(
            reminder,
            user_id=resolved_user_id,
            db_path=db_path,
            session=active_session,
        )
        if not was_snoozed:
            db.mark_reminder_fired(reminder["id"], user_id=resolved_user_id, db_path=db_path)
        dispatched += 1
    return dispatched


def run_poller(interval_seconds: int = 30, db_path: Optional[Path] = None) -> None:
    """Run the background reminder polling loop silently until interrupted."""
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    db.init_db(db_path)
    logger.info("Windows notifier poller started (interval=%ss).", interval_seconds)
    try:
        while True:
            count = poll_once(db_path=db_path)
            if count:
                logger.info("Dispatched %d due reminder(s).", count)
            time.sleep(interval_seconds)
    except KeyboardInterrupt:
        logger.info("Windows notifier poller stopped.")


if __name__ == "__main__":
    run_poller()
