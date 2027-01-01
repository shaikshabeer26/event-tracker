"""Tests for SQLite layer, FastAPI CRUD lifecycle, reminder recalculation, and notifier."""

from __future__ import annotations

import sys
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from backend.app import db, windows_notifier
from backend.app.main import app


@pytest.fixture()
def test_db(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    db_file = tmp_path / "test_events.db"
    monkeypatch.delenv("DATABASE_URL", raising=False)
    monkeypatch.setenv("EVENT_TRACKER_DB_PATH", str(db_file))
    db.dispose_engines()
    db.init_db(db_file)
    return db_file


def _auth_client(test_db: Path, username: str = "tester", password: str = "secret123") -> tuple[TestClient, dict[str, str], str]:
    client = TestClient(app)
    resp = client.post("/auth/register", json={"username": username, "password": password})
    assert resp.status_code == 201
    data = resp.json()
    headers = {"Authorization": f"Bearer {data['access_token']}"}
    return client, headers, data["user"]["id"]


def _future_utc(hours: int = 48) -> str:
    return (datetime.now(timezone.utc) + timedelta(hours=hours)).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def test_sqlite_pragmas_enabled(test_db: Path):
    conn = db.get_connection(test_db)
    try:
        wal = conn.execute("PRAGMA journal_mode;").fetchone()[0]
        fk = conn.execute("PRAGMA foreign_keys;").fetchone()[0]
        assert str(wal).lower() == "wal"
        assert fk == 1
    finally:
        conn.close()


def test_crud_lifecycle_and_reminder_recalculation(test_db: Path):
    client, headers, user_id = _auth_client(test_db)
    start_1 = _future_utc(hours=48)

    # Create event with default reminders (1440, 60, 15)
    create_resp = client.post(
        "/events",
        headers=headers,
        json={
            "title": "Cloud Native Workshop",
            "platform_name": "Zoom",
            "registration_url": "https://zoom.us/j/987654321",
            "start_time_utc": start_1,
            "original_tz": "Asia/Kolkata",
        },
    )
    assert create_resp.status_code == 201
    created = create_resp.json()
    event_id = created["id"]
    assert uuid.UUID(event_id).version == 7
    assert created["user_id"] == user_id
    assert created["status"] == "registered"
    assert created["deleted_at"] is None
    assert [r["offset_minutes"] for r in created["reminders"]] == [1440, 60, 15]
    assert all(uuid.UUID(r["id"]).version == 7 for r in created["reminders"])

    expected_60 = db.compute_trigger_utc(start_1, 60)
    rem_60 = next(r for r in created["reminders"] if r["offset_minutes"] == 60)
    assert rem_60["trigger_at_utc"] == expected_60

    # List upcoming events
    list_resp = client.get("/events", headers=headers)
    assert list_resp.status_code == 200
    assert any(e["id"] == event_id for e in list_resp.json())

    # Update start_time_utc and status -> reminders must recalculate
    start_2 = _future_utc(hours=72)
    patch_resp = client.patch(
        f"/events/{event_id}",
        headers=headers,
        json={"start_time_utc": start_2, "status": "attended"},
    )
    assert patch_resp.status_code == 200
    patched = patch_resp.json()
    assert patched["status"] == "attended"
    assert patched["start_time_utc"] == start_2
    new_rem_60 = next(r for r in patched["reminders"] if r["offset_minutes"] == 60)
    assert new_rem_60["trigger_at_utc"] == db.compute_trigger_utc(start_2, 60)

    # Soft delete event
    del_resp = client.delete(f"/events/{event_id}", headers=headers)
    assert del_resp.status_code == 200
    assert del_resp.json()["status"] == "deleted"

    # Excluded from GET /events
    after_list = client.get("/events?include_past=true", headers=headers).json()
    assert all(e["id"] != event_id for e in after_list)

    # Row still exists in SQLite with deleted_at populated
    raw = db.get_event(event_id, user_id=user_id, db_path=test_db, include_deleted=True)
    assert raw is not None
    assert raw["deleted_at"] is not None


def test_ist_naive_start_time_conversion(test_db: Path):
    client, headers, _ = _auth_client(test_db)
    resp = client.post(
        "/events",
        headers=headers,
        json={
            "title": "Evening IST Webinar",
            "start_time_utc": "2027-02-01T18:30:00",
            "original_tz": "Asia/Kolkata",
        },
    )
    assert resp.status_code == 201
    assert resp.json()["start_time_utc"] == "2027-02-01T13:00:00Z"


def test_pending_reminders_and_windows_notifier_poll(test_db: Path):
    client, headers, user_id = _auth_client(test_db)
    soon_start = (datetime.now(timezone.utc) + timedelta(minutes=10)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    create_resp = client.post(
        "/events",
        headers=headers,
        json={
            "title": "Starting Very Soon",
            "platform_name": "Google Meet",
            "registration_url": "https://meet.google.com/aaa-bbbb-ccc",
            "start_time_utc": soon_start,
            "original_tz": "Asia/Kolkata",
            "reminder_offsets": [15],
        },
    )
    assert create_resp.status_code == 201
    reminder_id = create_resp.json()["reminders"][0]["id"]

    pending_resp = client.get("/reminders/pending?within_minutes=60", headers=headers)
    assert pending_resp.status_code == 200
    pending = pending_resp.json()
    assert any(r["id"] == reminder_id for r in pending)

    # Poll once marks due reminder fired for active user only
    fired = windows_notifier.poll_once(user_id=user_id, db_path=test_db, session={"user_id": user_id})
    assert fired == 1
    assert client.get("/reminders/pending?within_minutes=60", headers=headers).json() == []

    # Snooze resets is_fired to 0 and moves trigger forward
    new_trigger = windows_notifier.snooze_event_reminder(
        reminder_id,
        user_id=user_id,
        minutes=10,
        db_path=test_db,
        session={"user_id": user_id},
    )
    assert new_trigger is not None
    assert len(client.get("/reminders/pending?within_minutes=15", headers=headers).json()) == 1


def test_desktop_ui_served(test_db: Path):
    client = TestClient(app)
    resp = client.get("/desktop")
    assert resp.status_code == 200
    assert "#F8FAFC" in resp.text
    assert "Sign In" in resp.text
    assert "Event Registration Tracker" in resp.text


def test_desktop_logo_served(test_db: Path):
    client = TestClient(app)
    resp = client.get("/assets/logo.png")
    logo_path = Path(__file__).resolve().parents[1] / "desktop" / "assets" / "logo.png"
    assert resp.status_code == 200
    assert resp.headers["content-type"] == "image/png"
    assert resp.content == logo_path.read_bytes()
