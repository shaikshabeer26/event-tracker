"""User-scoped database layer using SQLAlchemy (SQLite WAL+FK default, PostgreSQL ready).

Configure via `DATABASE_URL` environment variable:
- Default (dev/test): `sqlite:///<project>/backend/data/events.db` (or `EVENT_TRACKER_DB_PATH`)
- Production (Supabase / Neon / etc.): `postgresql://user:pass@host:5432/dbname`
"""

from __future__ import annotations

import os
import sqlite3
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Iterator, Optional
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from sqlalchemy import (
    Column,
    Engine,
    ForeignKey,
    Index,
    Integer,
    MetaData,
    Table,
    Text,
    and_,
    create_engine,
    event as sa_event,
    func,
    inspect,
    select,
    text,
)
from sqlalchemy.engine import Connection

from .ids import uuid7
from .models import (
    DEFAULT_REMINDER_OFFSETS,
    EventCreate,
    EventUpdate,
    SyncEventItem,
    SyncReminderItem,
)

DEFAULT_DB_PATH = Path(__file__).resolve().parent.parent / "data" / "events.db"

metadata = MetaData()

users_table = Table(
    "users",
    metadata,
    Column("id", Text, primary_key=True),
    Column("username", Text, nullable=False, unique=True),
    Column("password_hash", Text, nullable=False),
    Column("created_at", Text, nullable=False),
    Column("updated_at", Text, nullable=False),
)

events_table = Table(
    "events",
    metadata,
    Column("id", Text, primary_key=True),
    Column("user_id", Text, ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
    Column("title", Text, nullable=False),
    Column("platform_name", Text),
    Column("registration_url", Text),
    Column("start_time_utc", Text, nullable=False),
    Column("end_time_utc", Text),
    Column("original_tz", Text, default="Asia/Kolkata"),
    Column("status", Text, default="registered"),
    Column("raw_source_text", Text),
    Column("notes", Text),
    Column("updated_at", Text, nullable=False),
    Column("deleted_at", Text),
)

reminders_table = Table(
    "reminders",
    metadata,
    Column("id", Text, primary_key=True),
    Column("user_id", Text, ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
    Column("event_id", Text, ForeignKey("events.id", ondelete="CASCADE"), nullable=False),
    Column("offset_minutes", Integer, nullable=False),
    Column("trigger_at_utc", Text, nullable=False),
    Column("is_fired", Integer, default=0),
    Column("updated_at", Text, nullable=False),
    Column("deleted_at", Text),
)

Index("idx_events_user_updated", events_table.c.user_id, events_table.c.updated_at)
Index("idx_events_user_start", events_table.c.user_id, events_table.c.start_time_utc)
Index("idx_reminders_user_updated", reminders_table.c.user_id, reminders_table.c.updated_at)
Index("idx_reminders_pending", reminders_table.c.is_fired, reminders_table.c.trigger_at_utc)

_ENGINE_CACHE: dict[str, Engine] = {}


def get_db_path() -> Path:
    env_path = os.getenv("EVENT_TRACKER_DB_PATH")
    if env_path:
        return Path(env_path)
    return DEFAULT_DB_PATH


def normalize_database_url(raw_url: str) -> str:
    url = raw_url.strip()
    if url.startswith("postgres://"):
        return "postgresql+psycopg://" + url[len("postgres://"):]
    if url.startswith("postgresql://"):
        return "postgresql+psycopg://" + url[len("postgresql://"):]
    return url


def get_database_url(db_path: Optional[Path] = None) -> str:
    if db_path is not None:
        target = Path(db_path).resolve()
        target.parent.mkdir(parents=True, exist_ok=True)
        return f"sqlite:///{target}"
    env_url = os.getenv("DATABASE_URL", "").strip()
    if env_url:
        return normalize_database_url(env_url)
    target = get_db_path().resolve()
    target.parent.mkdir(parents=True, exist_ok=True)
    return f"sqlite:///{target}"


def get_engine(db_path: Optional[Path] = None) -> Engine:
    url = get_database_url(db_path)
    engine = _ENGINE_CACHE.get(url)
    if engine is not None:
        return engine

    is_sqlite = url.startswith("sqlite:")
    kwargs: dict[str, Any] = {"future": True}
    if is_sqlite:
        kwargs["connect_args"] = {"check_same_thread": False}
    else:
        kwargs["pool_pre_ping"] = True

    engine = create_engine(url, **kwargs)

    if is_sqlite:
        @sa_event.listens_for(engine, "connect")
        def _set_sqlite_pragmas(dbapi_conn: Any, _connection_record: Any) -> None:
            cursor = dbapi_conn.cursor()
            cursor.execute("PRAGMA journal_mode=WAL;")
            cursor.execute("PRAGMA foreign_keys=ON;")
            cursor.close()

    _ENGINE_CACHE[url] = engine
    return engine


def dispose_engines() -> None:
    for engine in list(_ENGINE_CACHE.values()):
        engine.dispose()
    _ENGINE_CACHE.clear()


@contextmanager
def db_session(db_path: Optional[Path] = None) -> Iterator[Connection]:
    engine = get_engine(db_path)
    with engine.begin() as conn:
        yield conn


def get_connection(db_path: Optional[Path] = None) -> sqlite3.Connection:
    """Direct sqlite3 connection helper kept for local SQLite diagnostics & tests."""
    target = Path(db_path) if db_path else get_db_path()
    target.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(target), check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    return conn


# ---------------------------------------------------------------------------
# Timestamp helpers (ISO-8601 UTC)
# ---------------------------------------------------------------------------

def utc_now_iso(include_ms: bool = False) -> str:
    """Return current UTC time in normalized ISO-8601 Z format."""
    now = datetime.now(timezone.utc)
    if include_ms:
        return now.isoformat(timespec="milliseconds").replace("+00:00", "Z")
    return now.replace(microsecond=0).isoformat().replace("+00:00", "Z")


def _safe_zoneinfo(tz_name: str) -> timezone | ZoneInfo:
    try:
        return ZoneInfo(tz_name)
    except ZoneInfoNotFoundError:
        return timezone.utc


def parse_utc_dt(value: str, default_tz: str = "UTC") -> datetime:
    raw = value.strip()
    if raw.endswith("Z"):
        raw = raw[:-1] + "+00:00"
    dt = datetime.fromisoformat(raw)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=_safe_zoneinfo(default_tz))
    return dt.astimezone(timezone.utc)


def to_utc_iso(value: str, default_tz: str = "Asia/Kolkata") -> str:
    """Parse an ISO-8601 timestamp (aware or naive) and normalize to UTC ISO-8601 Z."""
    dt = parse_utc_dt(value, default_tz=default_tz)
    return dt.replace(microsecond=0).isoformat().replace("+00:00", "Z")


def to_utc_iso_precise(value: str, default_tz: str = "UTC") -> str:
    """Normalize ISO-8601 timestamp to UTC Z preserving milliseconds when present."""
    dt = parse_utc_dt(value, default_tz=default_tz)
    if dt.microsecond:
        return dt.isoformat(timespec="milliseconds").replace("+00:00", "Z")
    return dt.isoformat(timespec="seconds").replace("+00:00", "Z")


def is_newer_timestamp(incoming: str, existing: str) -> bool:
    """Return True if `incoming` ISO-8601 UTC timestamp is strictly newer than `existing`."""
    return parse_utc_dt(incoming) > parse_utc_dt(existing)


def compute_trigger_utc(start_time_utc: str, offset_minutes: int) -> str:
    """Compute trigger_at_utc = start_time_utc - offset_minutes."""
    start_dt = parse_utc_dt(start_time_utc, default_tz="UTC")
    trigger_dt = start_dt - timedelta(minutes=offset_minutes)
    return trigger_dt.replace(microsecond=0).isoformat().replace("+00:00", "Z")


# ---------------------------------------------------------------------------
# Schema init & backward-compatible migration
# ---------------------------------------------------------------------------

def _migrate_existing_schema(engine: Engine) -> None:
    """Safely upgrade pre-auth SQLite databases by adding missing user_id / deleted_at columns."""
    inspector = inspect(engine)
    existing_tables = set(inspector.get_table_names())
    is_sqlite = engine.dialect.name == "sqlite"

    with engine.begin() as conn:
        if "events" in existing_tables:
            event_cols = {col["name"] for col in inspector.get_columns("events")}
            if "user_id" not in event_cols:
                conn.execute(text("ALTER TABLE events ADD COLUMN user_id TEXT REFERENCES users(id) ON DELETE CASCADE"))
            if "deleted_at" not in event_cols:
                conn.execute(text("ALTER TABLE events ADD COLUMN deleted_at TEXT"))

        if "reminders" in existing_tables:
            rem_cols = {col["name"] for col in inspector.get_columns("reminders")}
            if "user_id" not in rem_cols:
                conn.execute(text("ALTER TABLE reminders ADD COLUMN user_id TEXT REFERENCES users(id) ON DELETE CASCADE"))
            if "deleted_at" not in rem_cols:
                conn.execute(text("ALTER TABLE reminders ADD COLUMN deleted_at TEXT"))

        if is_sqlite:
            conn.execute(
                text("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_username_lower ON users(LOWER(username))")
            )


def init_db(db_path: Optional[Path] = None) -> None:
    engine = get_engine(db_path)
    # Create users table first, migrate legacy columns before creating indexes on user_id
    users_table.create(bind=engine, checkfirst=True)
    _migrate_existing_schema(engine)
    metadata.create_all(bind=engine, checkfirst=True)


# ---------------------------------------------------------------------------
# Users CRUD
# ---------------------------------------------------------------------------

def _normalize_username(username: str) -> str:
    return username.strip()


def get_user_by_username(username: str, db_path: Optional[Path] = None) -> Optional[dict]:
    cleaned = _normalize_username(username).lower()
    if not cleaned:
        return None
    with db_session(db_path) as conn:
        row = conn.execute(
            select(users_table).where(func.lower(users_table.c.username) == cleaned)
        ).mappings().first()
        return dict(row) if row else None


def get_user_by_id(user_id: str, db_path: Optional[Path] = None) -> Optional[dict]:
    with db_session(db_path) as conn:
        row = conn.execute(
            select(users_table).where(users_table.c.id == user_id)
        ).mappings().first()
        return dict(row) if row else None


def create_user(username: str, password_hash: str, db_path: Optional[Path] = None) -> dict:
    cleaned = _normalize_username(username)
    if not cleaned:
        raise ValueError("Username cannot be empty.")
    if get_user_by_username(cleaned, db_path=db_path) is not None:
        raise ValueError("Username is already taken.")

    now = utc_now_iso(include_ms=True)
    user_id = uuid7()
    with db_session(db_path) as conn:
        conn.execute(
            users_table.insert().values(
                id=user_id,
                username=cleaned,
                password_hash=password_hash,
                created_at=now,
                updated_at=now,
            )
        )
        row = conn.execute(
            select(users_table).where(users_table.c.id == user_id)
        ).mappings().first()
        return dict(row)  # type: ignore[arg-type]


def public_user(user: dict) -> dict:
    return {
        "id": user["id"],
        "username": user["username"],
        "created_at": user["created_at"],
        "updated_at": user["updated_at"],
    }


# ---------------------------------------------------------------------------
# Events & Reminders CRUD (strictly scoped by user_id)
# ---------------------------------------------------------------------------

def _fetch_reminders_for_event(conn: Connection, user_id: str, event_id: str) -> list[dict]:
    rows = conn.execute(
        select(reminders_table)
        .where(
            and_(
                reminders_table.c.user_id == user_id,
                reminders_table.c.event_id == event_id,
                reminders_table.c.deleted_at.is_(None),
            )
        )
        .order_by(reminders_table.c.offset_minutes.desc())
    ).mappings().all()
    return [dict(r) for r in rows]


def _event_row_to_dict(conn: Connection, user_id: str, row: Any) -> dict:
    ev = dict(row)
    ev["reminders"] = _fetch_reminders_for_event(conn, user_id, ev["id"])
    return ev


def create_event(payload: EventCreate, user_id: str, db_path: Optional[Path] = None) -> dict:
    now = utc_now_iso(include_ms=True)
    event_id = payload.id.strip() if payload.id else uuid7()
    start_utc = to_utc_iso(payload.start_time_utc, default_tz=payload.original_tz)
    end_utc = to_utc_iso(payload.end_time_utc, default_tz=payload.original_tz) if payload.end_time_utc else None
    offsets = payload.reminder_offsets if payload.reminder_offsets is not None else list(DEFAULT_REMINDER_OFFSETS)

    with db_session(db_path) as conn:
        # Never overwrite another user's record if a client supplies an existing ID
        existing = conn.execute(
            select(events_table.c.user_id).where(events_table.c.id == event_id)
        ).first()
        if existing is not None:
            raise ValueError("An event with this ID already exists.")

        conn.execute(
            events_table.insert().values(
                id=event_id,
                user_id=user_id,
                title=payload.title.strip(),
                platform_name=payload.platform_name.strip() if payload.platform_name else None,
                registration_url=payload.registration_url.strip() if payload.registration_url else None,
                start_time_utc=start_utc,
                end_time_utc=end_utc,
                original_tz=payload.original_tz,
                status=payload.status,
                raw_source_text=payload.raw_source_text,
                notes=payload.notes,
                updated_at=now,
                deleted_at=None,
            )
        )

        for offset in offsets:
            reminder_id = uuid7()
            trigger_utc = compute_trigger_utc(start_utc, offset)
            conn.execute(
                reminders_table.insert().values(
                    id=reminder_id,
                    user_id=user_id,
                    event_id=event_id,
                    offset_minutes=int(offset),
                    trigger_at_utc=trigger_utc,
                    is_fired=0,
                    updated_at=now,
                    deleted_at=None,
                )
            )

        row = conn.execute(
            select(events_table).where(
                and_(events_table.c.id == event_id, events_table.c.user_id == user_id)
            )
        ).mappings().first()
        return _event_row_to_dict(conn, user_id, row)


def get_event(
    event_id: str,
    user_id: str,
    db_path: Optional[Path] = None,
    include_deleted: bool = False,
) -> Optional[dict]:
    conditions = [events_table.c.id == event_id, events_table.c.user_id == user_id]
    if not include_deleted:
        conditions.append(events_table.c.deleted_at.is_(None))
    with db_session(db_path) as conn:
        row = conn.execute(select(events_table).where(and_(*conditions))).mappings().first()
        if not row:
            return None
        return _event_row_to_dict(conn, user_id, row)


def list_events(
    user_id: str,
    include_past: bool = False,
    db_path: Optional[Path] = None,
) -> list[dict]:
    now = utc_now_iso()
    conditions = [events_table.c.user_id == user_id, events_table.c.deleted_at.is_(None)]
    if not include_past:
        conditions.append(events_table.c.start_time_utc >= now)

    with db_session(db_path) as conn:
        rows = conn.execute(
            select(events_table)
            .where(and_(*conditions))
            .order_by(events_table.c.start_time_utc.asc())
        ).mappings().all()
        return [_event_row_to_dict(conn, user_id, r) for r in rows]


def update_event(
    event_id: str,
    payload: EventUpdate,
    user_id: str,
    db_path: Optional[Path] = None,
) -> Optional[dict]:
    updates = payload.model_dump(exclude_unset=True)
    if not updates:
        return get_event(event_id, user_id=user_id, db_path=db_path)

    now = utc_now_iso(include_ms=True)
    with db_session(db_path) as conn:
        existing = conn.execute(
            select(events_table).where(
                and_(
                    events_table.c.id == event_id,
                    events_table.c.user_id == user_id,
                    events_table.c.deleted_at.is_(None),
                )
            )
        ).mappings().first()
        if not existing:
            return None

        tz_name = updates.get("original_tz") or existing["original_tz"] or "Asia/Kolkata"
        start_changed = False
        new_start_utc = existing["start_time_utc"]

        if "start_time_utc" in updates and updates["start_time_utc"] is not None:
            new_start_utc = to_utc_iso(updates["start_time_utc"], default_tz=tz_name)
            updates["start_time_utc"] = new_start_utc
            start_changed = new_start_utc != existing["start_time_utc"]

        if "end_time_utc" in updates and updates["end_time_utc"] is not None:
            updates["end_time_utc"] = to_utc_iso(updates["end_time_utc"], default_tz=tz_name)

        if "title" in updates and updates["title"] is not None:
            updates["title"] = updates["title"].strip()

        updates["updated_at"] = now
        conn.execute(
            events_table.update()
            .where(and_(events_table.c.id == event_id, events_table.c.user_id == user_id))
            .values(**updates)
        )

        if start_changed:
            rems = conn.execute(
                select(reminders_table.c.id, reminders_table.c.offset_minutes).where(
                    and_(
                        reminders_table.c.event_id == event_id,
                        reminders_table.c.user_id == user_id,
                        reminders_table.c.deleted_at.is_(None),
                    )
                )
            ).mappings().all()
            for rem in rems:
                new_trigger = compute_trigger_utc(new_start_utc, rem["offset_minutes"])
                conn.execute(
                    reminders_table.update()
                    .where(
                        and_(
                            reminders_table.c.id == rem["id"],
                            reminders_table.c.user_id == user_id,
                        )
                    )
                    .values(trigger_at_utc=new_trigger, is_fired=0, updated_at=now)
                )

        row = conn.execute(
            select(events_table).where(
                and_(events_table.c.id == event_id, events_table.c.user_id == user_id)
            )
        ).mappings().first()
        return _event_row_to_dict(conn, user_id, row)


def soft_delete_event(
    event_id: str,
    user_id: str,
    db_path: Optional[Path] = None,
) -> bool:
    now = utc_now_iso(include_ms=True)
    with db_session(db_path) as conn:
        result = conn.execute(
            events_table.update()
            .where(
                and_(
                    events_table.c.id == event_id,
                    events_table.c.user_id == user_id,
                    events_table.c.deleted_at.is_(None),
                )
            )
            .values(deleted_at=now, updated_at=now)
        )
        if result.rowcount == 0:
            return False
        # Soft-delete child reminders too so synced clients cancel exact alarms
        conn.execute(
            reminders_table.update()
            .where(
                and_(
                    reminders_table.c.event_id == event_id,
                    reminders_table.c.user_id == user_id,
                    reminders_table.c.deleted_at.is_(None),
                )
            )
            .values(deleted_at=now, updated_at=now)
        )
        return True


def get_pending_reminders(
    user_id: str,
    within_minutes: int = 60,
    include_overdue: bool = True,
    db_path: Optional[Path] = None,
) -> list[dict]:
    now_dt = datetime.now(timezone.utc).replace(microsecond=0)
    upper_utc = (now_dt + timedelta(minutes=within_minutes)).isoformat().replace("+00:00", "Z")
    now_utc = now_dt.isoformat().replace("+00:00", "Z")

    conditions = [
        reminders_table.c.user_id == user_id,
        events_table.c.user_id == user_id,
        reminders_table.c.is_fired == 0,
        reminders_table.c.deleted_at.is_(None),
        events_table.c.deleted_at.is_(None),
        events_table.c.status == "registered",
        reminders_table.c.trigger_at_utc <= upper_utc,
    ]
    if not include_overdue:
        conditions.append(reminders_table.c.trigger_at_utc >= now_utc)

    with db_session(db_path) as conn:
        stmt = (
            select(
                reminders_table.c.id,
                reminders_table.c.user_id,
                reminders_table.c.event_id,
                reminders_table.c.offset_minutes,
                reminders_table.c.trigger_at_utc,
                reminders_table.c.is_fired,
                reminders_table.c.updated_at,
                reminders_table.c.deleted_at,
                events_table.c.title.label("event_title"),
                events_table.c.platform_name,
                events_table.c.registration_url,
                events_table.c.start_time_utc.label("event_start_time_utc"),
            )
            .join(events_table, events_table.c.id == reminders_table.c.event_id)
            .where(and_(*conditions))
            .order_by(reminders_table.c.trigger_at_utc.asc())
        )
        return [dict(r) for r in conn.execute(stmt).mappings().all()]


def mark_reminder_fired(
    reminder_id: str,
    user_id: str,
    db_path: Optional[Path] = None,
) -> bool:
    now = utc_now_iso(include_ms=True)
    with db_session(db_path) as conn:
        res = conn.execute(
            reminders_table.update()
            .where(
                and_(
                    reminders_table.c.id == reminder_id,
                    reminders_table.c.user_id == user_id,
                )
            )
            .values(is_fired=1, updated_at=now)
        )
        return res.rowcount > 0


def snooze_reminder(
    reminder_id: str,
    user_id: str,
    minutes: int = 10,
    db_path: Optional[Path] = None,
) -> Optional[str]:
    now_dt = datetime.now(timezone.utc)
    new_trigger = (now_dt + timedelta(minutes=minutes)).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    now_utc = now_dt.isoformat(timespec="milliseconds").replace("+00:00", "Z")
    with db_session(db_path) as conn:
        res = conn.execute(
            reminders_table.update()
            .where(
                and_(
                    reminders_table.c.id == reminder_id,
                    reminders_table.c.user_id == user_id,
                    reminders_table.c.deleted_at.is_(None),
                )
            )
            .values(trigger_at_utc=new_trigger, is_fired=0, updated_at=now_utc)
        )
        if res.rowcount == 0:
            return None
    return new_trigger


# ---------------------------------------------------------------------------
# Automatic Delta Sync (Last-Write-Wins, strictly scoped to user_id)
# ---------------------------------------------------------------------------

def sync_delta(
    user_id: str,
    last_synced_at: Optional[str],
    incoming_events: list[SyncEventItem],
    incoming_reminders: list[SyncReminderItem],
    db_path: Optional[Path] = None,
) -> dict[str, Any]:
    """Apply client changes using LWW on `updated_at` and return server delta."""
    server_time = utc_now_iso(include_ms=True)
    since_dt = parse_utc_dt(last_synced_at) if last_synced_at else None

    with db_session(db_path) as conn:
        # 1. Merge incoming events (LWW, strict user isolation)
        for ev in incoming_events:
            incoming_updated = to_utc_iso_precise(ev.updated_at)
            incoming_start = to_utc_iso(ev.start_time_utc, default_tz=ev.original_tz)
            incoming_end = to_utc_iso(ev.end_time_utc, default_tz=ev.original_tz) if ev.end_time_utc else None
            incoming_deleted = to_utc_iso_precise(ev.deleted_at) if ev.deleted_at else None

            existing = conn.execute(
                select(events_table.c.user_id, events_table.c.updated_at).where(
                    events_table.c.id == ev.id
                )
            ).mappings().first()

            if existing is None:
                conn.execute(
                    events_table.insert().values(
                        id=ev.id,
                        user_id=user_id,
                        title=ev.title.strip(),
                        platform_name=ev.platform_name.strip() if ev.platform_name else None,
                        registration_url=ev.registration_url.strip() if ev.registration_url else None,
                        start_time_utc=incoming_start,
                        end_time_utc=incoming_end,
                        original_tz=ev.original_tz,
                        status=ev.status,
                        raw_source_text=ev.raw_source_text,
                        notes=ev.notes,
                        updated_at=incoming_updated,
                        deleted_at=incoming_deleted,
                    )
                )
            elif existing["user_id"] != user_id:
                # Strict isolation: never overwrite or leak another user's event ID
                continue
            elif is_newer_timestamp(incoming_updated, existing["updated_at"]):
                conn.execute(
                    events_table.update()
                    .where(and_(events_table.c.id == ev.id, events_table.c.user_id == user_id))
                    .values(
                        title=ev.title.strip(),
                        platform_name=ev.platform_name.strip() if ev.platform_name else None,
                        registration_url=ev.registration_url.strip() if ev.registration_url else None,
                        start_time_utc=incoming_start,
                        end_time_utc=incoming_end,
                        original_tz=ev.original_tz,
                        status=ev.status,
                        raw_source_text=ev.raw_source_text,
                        notes=ev.notes,
                        updated_at=incoming_updated,
                        deleted_at=incoming_deleted,
                    )
                )

        # 2. Merge incoming reminders (LWW, strict user isolation + parent ownership check)
        for rem in incoming_reminders:
            parent_ev = conn.execute(
                select(events_table.c.user_id).where(events_table.c.id == rem.event_id)
            ).mappings().first()
            if parent_ev is None or parent_ev["user_id"] != user_id:
                continue

            incoming_updated = to_utc_iso_precise(rem.updated_at)
            incoming_trigger = to_utc_iso(rem.trigger_at_utc, default_tz="UTC")
            incoming_deleted = to_utc_iso_precise(rem.deleted_at) if rem.deleted_at else None

            existing_rem = conn.execute(
                select(reminders_table.c.user_id, reminders_table.c.updated_at).where(
                    reminders_table.c.id == rem.id
                )
            ).mappings().first()

            if existing_rem is None:
                conn.execute(
                    reminders_table.insert().values(
                        id=rem.id,
                        user_id=user_id,
                        event_id=rem.event_id,
                        offset_minutes=int(rem.offset_minutes),
                        trigger_at_utc=incoming_trigger,
                        is_fired=int(rem.is_fired),
                        updated_at=incoming_updated,
                        deleted_at=incoming_deleted,
                    )
                )
            elif existing_rem["user_id"] != user_id:
                continue
            elif is_newer_timestamp(incoming_updated, existing_rem["updated_at"]):
                conn.execute(
                    reminders_table.update()
                    .where(and_(reminders_table.c.id == rem.id, reminders_table.c.user_id == user_id))
                    .values(
                        offset_minutes=int(rem.offset_minutes),
                        trigger_at_utc=incoming_trigger,
                        is_fired=int(rem.is_fired),
                        updated_at=incoming_updated,
                        deleted_at=incoming_deleted,
                    )
                )

        # 3. Return all records for this user updated after `last_synced_at`
        all_events = conn.execute(
            select(events_table)
            .where(events_table.c.user_id == user_id)
            .order_by(events_table.c.updated_at.asc())
        ).mappings().all()

        all_reminders = conn.execute(
            select(reminders_table)
            .where(reminders_table.c.user_id == user_id)
            .order_by(reminders_table.c.updated_at.asc())
        ).mappings().all()

        def _include(row_dict: dict) -> bool:
            if since_dt is None:
                return True
            return parse_utc_dt(row_dict["updated_at"]) > since_dt

        delta_events = [
            {
                "id": r["id"],
                "title": r["title"],
                "platform_name": r["platform_name"],
                "registration_url": r["registration_url"],
                "start_time_utc": r["start_time_utc"],
                "end_time_utc": r["end_time_utc"],
                "original_tz": r["original_tz"] or "Asia/Kolkata",
                "status": r["status"] or "registered",
                "raw_source_text": r["raw_source_text"],
                "notes": r["notes"],
                "updated_at": r["updated_at"],
                "deleted_at": r["deleted_at"],
            }
            for r in all_events
            if _include(dict(r))
        ]

        delta_reminders = [
            {
                "id": r["id"],
                "event_id": r["event_id"],
                "offset_minutes": r["offset_minutes"],
                "trigger_at_utc": r["trigger_at_utc"],
                "is_fired": r["is_fired"],
                "updated_at": r["updated_at"],
                "deleted_at": r["deleted_at"],
            }
            for r in all_reminders
            if _include(dict(r))
        ]

    return {
        "server_time": server_time,
        "events": delta_events,
        "reminders": delta_reminders,
    }
