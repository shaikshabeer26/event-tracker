"""Tests for Auth (register/login/401), cross-user isolation, migration, and LWW delta sync."""

from __future__ import annotations

import sqlite3
import sys
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from backend.app import db, windows_notifier
from backend.app.ids import uuid7
from backend.app.main import app


@pytest.fixture()
def test_db(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    db_file = tmp_path / "sync_test.db"
    monkeypatch.delenv("DATABASE_URL", raising=False)
    monkeypatch.setenv("EVENT_TRACKER_DB_PATH", str(db_file))
    monkeypatch.setenv("JWT_SECRET", "test-secret-for-auth-and-sync-suite")
    db.dispose_engines()
    db.init_db(db_file)
    return db_file


def _register_and_headers(client: TestClient, username: str, password: str = "password123") -> tuple[str, dict[str, str]]:
    resp = client.post("/auth/register", json={"username": username, "password": password})
    assert resp.status_code == 201, resp.text
    data = resp.json()
    return data["user"]["id"], {"Authorization": f"Bearer {data['access_token']}"}


def _future_utc(hours: int = 48) -> str:
    return (datetime.now(timezone.utc) + timedelta(hours=hours)).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def test_register_login_duplicate_and_unauthorized(test_db: Path):
    client = TestClient(app)

    # All protected endpoints must reject unauthenticated requests with 401
    assert client.get("/auth/me").status_code == 401
    assert client.get("/events").status_code == 401
    assert client.post("/events", json={"title": "X", "start_time_utc": _future_utc()}).status_code == 401
    assert client.post("/extract", json={"input": "https://unstop.com/test"}).status_code == 401
    assert client.get("/reminders/pending").status_code == 401
    assert client.post("/sync", json={"last_synced_at": None, "events": [], "reminders": []}).status_code == 401

    # Register trims whitespace and stores UUIDv7 user ID
    reg = client.post("/auth/register", json={"username": "  Alice  ", "password": "strongpassword"})
    assert reg.status_code == 201
    reg_data = reg.json()
    assert reg_data["user"]["username"] == "Alice"
    assert uuid.UUID(reg_data["user"]["id"]).version == 7
    assert "password_hash" not in reg_data["user"]

    # Password stored hashed (never plaintext)
    stored = db.get_user_by_username("alice", db_path=test_db)
    assert stored is not None
    assert stored["password_hash"] != "strongpassword"
    assert stored["password_hash"].startswith("$2")

    # Duplicate username (case-insensitive) rejected with 409
    dup = client.post("/auth/register", json={"username": "alice", "password": "otherpassword"})
    assert dup.status_code == 409

    # Login failure with wrong password -> 401
    bad_login = client.post("/auth/login", json={"username": "ALICE", "password": "wrongpassword"})
    assert bad_login.status_code == 401

    # Login success (case-insensitive) -> 200 and /auth/me works
    good_login = client.post("/auth/login", json={"username": "alice", "password": "strongpassword"})
    assert good_login.status_code == 200
    token = good_login.json()["access_token"]
    me = client.get("/auth/me", headers={"Authorization": f"Bearer {token}"})
    assert me.status_code == 200
    assert me.json()["username"] == "Alice"


def test_cross_user_isolation(test_db: Path):
    client = TestClient(app)
    alice_id, alice_headers = _register_and_headers(client, "alice")
    bob_id, bob_headers = _register_and_headers(client, "bob")

    # Alice creates an event due soon
    soon = (datetime.now(timezone.utc) + timedelta(minutes=10)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    ev_resp = client.post(
        "/events",
        headers=alice_headers,
        json={
            "title": "Alice Private Hackathon",
            "platform_name": "Devfolio",
            "start_time_utc": soon,
            "reminder_offsets": [15],
        },
    )
    assert ev_resp.status_code == 201
    alice_event = ev_resp.json()
    alice_rem_id = alice_event["reminders"][0]["id"]

    # Bob cannot list, patch, delete, snooze, or see Alice's pending reminders
    assert client.get("/events?include_past=true", headers=bob_headers).json() == []
    assert client.patch(f"/events/{alice_event['id']}", headers=bob_headers, json={"title": "Hacked"}).status_code == 404
    assert client.delete(f"/events/{alice_event['id']}", headers=bob_headers).status_code == 404
    assert client.get("/reminders/pending?within_minutes=60", headers=bob_headers).json() == []
    assert client.post(f"/reminders/{alice_rem_id}/snooze", headers=bob_headers).status_code == 404

    # Bob cannot overwrite Alice's event via POST /sync using Alice's event ID
    future_ts = (datetime.now(timezone.utc) + timedelta(hours=5)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    sync_bob = client.post(
        "/sync",
        headers=bob_headers,
        json={
            "last_synced_at": None,
            "events": [
                {
                    "id": alice_event["id"],
                    "title": "Bob Overwrite Attempt",
                    "start_time_utc": soon,
                    "original_tz": "Asia/Kolkata",
                    "status": "cancelled",
                    "updated_at": future_ts,
                }
            ],
            "reminders": [
                {
                    "id": alice_rem_id,
                    "event_id": alice_event["id"],
                    "offset_minutes": 15,
                    "trigger_at_utc": soon,
                    "is_fired": 1,
                    "updated_at": future_ts,
                }
            ],
        },
    )
    assert sync_bob.status_code == 200
    assert sync_bob.json()["events"] == []
    assert sync_bob.json()["reminders"] == []

    # Alice's record remains untouched
    alice_check = db.get_event(alice_event["id"], user_id=alice_id, db_path=test_db)
    assert alice_check is not None
    assert alice_check["title"] == "Alice Private Hackathon"
    assert alice_check["status"] == "registered"

    # Notifier poll for Bob fires 0 reminders (even though Alice's reminder is due)
    assert windows_notifier.poll_once(user_id=bob_id, db_path=test_db, session={"user_id": bob_id}) == 0
    assert windows_notifier.poll_once(user_id=alice_id, db_path=test_db, session={"user_id": alice_id}) == 1


def test_two_device_delta_sync_and_lww_resolution(test_db: Path):
    client = TestClient(app)
    _, headers = _register_and_headers(client, "charlie")

    base_time = datetime.now(timezone.utc)
    t1 = (base_time - timedelta(seconds=30)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    t2 = (base_time - timedelta(seconds=10)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    t3 = (base_time + timedelta(seconds=5)).isoformat(timespec="milliseconds").replace("+00:00", "Z")

    event_id = uuid7()
    rem_id = uuid7()
    start_utc = _future_utc(hours=24)
    trigger_utc = db.compute_trigger_utc(start_utc, 60)

    # Device 1 (Windows) creates event + reminder and pushes via /sync
    d1_push = client.post(
        "/sync",
        headers=headers,
        json={
            "last_synced_at": None,
            "events": [
                {
                    "id": event_id,
                    "title": "Devfolio ETHGlobal Sync Test",
                    "platform_name": "Devfolio",
                    "registration_url": "https://devfolio.co/test",
                    "start_time_utc": start_utc,
                    "original_tz": "Asia/Kolkata",
                    "status": "registered",
                    "updated_at": t1,
                }
            ],
            "reminders": [
                {
                    "id": rem_id,
                    "event_id": event_id,
                    "offset_minutes": 60,
                    "trigger_at_utc": trigger_utc,
                    "is_fired": 0,
                    "updated_at": t1,
                }
            ],
        },
    )
    assert d1_push.status_code == 200
    d1_server_time = d1_push.json()["server_time"]

    # Device 2 (Android) initial pull receives Device 1's event + reminder
    d2_pull = client.post("/sync", headers=headers, json={"last_synced_at": None, "events": [], "reminders": []})
    assert d2_pull.status_code == 200
    d2_data = d2_pull.json()
    assert len(d2_data["events"]) == 1
    assert d2_data["events"][0]["title"] == "Devfolio ETHGlobal Sync Test"
    assert len(d2_data["reminders"]) == 1
    d2_last_sync = d2_data["server_time"]

    # Device 2 edits title with newer timestamp (t2)
    d2_edit = client.post(
        "/sync",
        headers=headers,
        json={
            "last_synced_at": d2_last_sync,
            "events": [
                {
                    "id": event_id,
                    "title": "Updated On Android",
                    "platform_name": "Devfolio",
                    "start_time_utc": start_utc,
                    "original_tz": "Asia/Kolkata",
                    "status": "registered",
                    "updated_at": t2,
                }
            ],
            "reminders": [],
        },
    )
    assert d2_edit.status_code == 200

    # Stale write from Device 1 (t1 < t2) must lose under LWW
    d1_stale = client.post(
        "/sync",
        headers=headers,
        json={
            "last_synced_at": d1_server_time,
            "events": [
                {
                    "id": event_id,
                    "title": "Stale Windows Title",
                    "platform_name": "Devfolio",
                    "start_time_utc": start_utc,
                    "original_tz": "Asia/Kolkata",
                    "status": "registered",
                    "updated_at": t1,
                }
            ],
            "reminders": [],
        },
    )
    assert d1_stale.status_code == 200
    # Device 1 receives Android's newer edit because t2 > t1 (wait: filter is relative to d1_server_time; pull full if t2 < server_time)
    verify_win = client.get("/events?include_past=true", headers=headers).json()
    assert len(verify_win) == 1
    assert verify_win[0]["title"] == "Updated On Android"

    # Device 2 soft-deletes event + reminder with newest timestamp (t3)
    d2_delete = client.post(
        "/sync",
        headers=headers,
        json={
            "last_synced_at": d2_edit.json()["server_time"],
            "events": [
                {
                    "id": event_id,
                    "title": "Updated On Android",
                    "platform_name": "Devfolio",
                    "start_time_utc": start_utc,
                    "original_tz": "Asia/Kolkata",
                    "status": "registered",
                    "updated_at": t3,
                    "deleted_at": t3,
                }
            ],
            "reminders": [
                {
                    "id": rem_id,
                    "event_id": event_id,
                    "offset_minutes": 60,
                    "trigger_at_utc": trigger_utc,
                    "is_fired": 0,
                    "updated_at": t3,
                    "deleted_at": t3,
                }
            ],
        },
    )
    assert d2_delete.status_code == 200

    # Device 1 pulls tombstone delta and sees deleted_at populated
    d1_pull_tombstone = client.post(
        "/sync",
        headers=headers,
        json={"last_synced_at": d1_server_time, "events": [], "reminders": []},
    )
    assert d1_pull_tombstone.status_code == 200
    tombstones = d1_pull_tombstone.json()
    assert len(tombstones["events"]) == 1
    assert tombstones["events"][0]["deleted_at"] == t3
    assert len(tombstones["reminders"]) == 1
    assert tombstones["reminders"][0]["deleted_at"] == t3

    # Active GET /events excludes the soft-deleted event
    assert client.get("/events?include_past=true", headers=headers).json() == []


def test_legacy_sqlite_migration(tmp_path: Path, monkeypatch: pytest.MonkeyPatch):
    """Ensure pre-auth SQLite DBs without user_id/deleted_at migrate cleanly without crashing."""
    legacy_db = tmp_path / "legacy.db"
    conn = sqlite3.connect(str(legacy_db))
    conn.executescript(
        """
        CREATE TABLE events (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            platform_name TEXT,
            registration_url TEXT,
            start_time_utc TEXT NOT NULL,
            end_time_utc TEXT,
            original_tz TEXT DEFAULT 'Asia/Kolkata',
            status TEXT DEFAULT 'registered',
            raw_source_text TEXT,
            notes TEXT,
            updated_at TEXT NOT NULL,
            deleted_at TEXT
        );
        CREATE TABLE reminders (
            id TEXT PRIMARY KEY,
            event_id TEXT NOT NULL REFERENCES events(id) ON DELETE CASCADE,
            offset_minutes INTEGER NOT NULL,
            trigger_at_utc TEXT NOT NULL,
            is_fired INTEGER DEFAULT 0,
            updated_at TEXT NOT NULL
        );
        """
    )
    conn.commit()
    conn.close()

    monkeypatch.delenv("DATABASE_URL", raising=False)
    monkeypatch.setenv("EVENT_TRACKER_DB_PATH", str(legacy_db))
    db.dispose_engines()
    db.init_db(legacy_db)

    conn = sqlite3.connect(str(legacy_db))
    try:
        tables = {r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
        assert "users" in tables
        event_cols = {r[1] for r in conn.execute("PRAGMA table_info(events)").fetchall()}
        rem_cols = {r[1] for r in conn.execute("PRAGMA table_info(reminders)").fetchall()}
        assert "user_id" in event_cols
        assert "user_id" in rem_cols
        assert "deleted_at" in rem_cols
    finally:
        conn.close()
