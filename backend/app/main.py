"""FastAPI application for Event Registration Tracker (Auth + Delta Sync)."""

from __future__ import annotations

from contextlib import asynccontextmanager
from pathlib import Path
from typing import AsyncIterator

from fastapi import Depends, FastAPI, HTTPException, Query, status
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse

from . import auth, db
from .extractor import extract_event
from .models import (
    AuthCredentials,
    AuthResponse,
    EventCreate,
    EventDraft,
    EventOut,
    EventUpdate,
    ExtractRequest,
    PendingReminderOut,
    SyncRequest,
    SyncResponse,
    UserOut,
)

STATIC_DIR = Path(__file__).resolve().parent / "static"
DESKTOP_UI_PATH = Path(__file__).resolve().parent.parent.parent / "desktop" / "index.html"


@asynccontextmanager
async def lifespan(_: FastAPI) -> AsyncIterator[None]:
    db.init_db()
    yield


app = FastAPI(
    title="Event Registration Tracker API",
    version="0.3.0",
    description="Authenticated, local-first, cross-device delta-sync backend for event registrations.",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/", include_in_schema=False)
def serve_test_ui() -> FileResponse:
    if DESKTOP_UI_PATH.exists():
        return FileResponse(DESKTOP_UI_PATH)
    index_path = STATIC_DIR / "index.html"
    if not index_path.exists():
        raise HTTPException(status_code=404, detail="UI not found.")
    return FileResponse(index_path)


@app.get("/desktop", include_in_schema=False)
def serve_desktop_ui() -> FileResponse:
    if not DESKTOP_UI_PATH.exists():
        raise HTTPException(status_code=404, detail="Desktop UI not found.")
    return FileResponse(DESKTOP_UI_PATH)


@app.get("/assets/logo.png", include_in_schema=False)
def serve_desktop_logo() -> FileResponse:
    logo_path = DESKTOP_UI_PATH.parent / "assets" / "logo.png"
    if not logo_path.exists():
        raise HTTPException(status_code=404, detail="Desktop logo not found.")
    return FileResponse(logo_path, media_type="image/png")


@app.get("/health")
def health_check() -> dict[str, str]:
    dialect = db.get_engine().dialect.name
    return {"status": "ok", "dialect": dialect}


# ---------------------------------------------------------------------------
# Auth endpoints
# ---------------------------------------------------------------------------

@app.post("/auth/register", response_model=AuthResponse, status_code=status.HTTP_201_CREATED)
def register(payload: AuthCredentials) -> AuthResponse:
    """Create a new user account and return a JWT bearer token."""
    username = payload.username.strip()
    if len(username) < 3:
        raise HTTPException(status_code=400, detail="Username must be at least 3 characters.")
    if len(payload.password) < 6:
        raise HTTPException(status_code=400, detail="Password must be at least 6 characters.")
    if db.get_user_by_username(username) is not None:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Username is already taken.")

    password_hash = auth.hash_password(payload.password)
    try:
        user = db.create_user(username=username, password_hash=password_hash)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc

    token = auth.create_access_token(user_id=user["id"], username=user["username"])
    return AuthResponse(access_token=token, user=UserOut(**db.public_user(user)))


@app.post("/auth/login", response_model=AuthResponse)
def login(payload: AuthCredentials) -> AuthResponse:
    """Verify username and password and return a JWT bearer token."""
    user = db.get_user_by_username(payload.username)
    if not user or not auth.verify_password(payload.password, user["password_hash"]):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid username or password.",
            headers={"WWW-Authenticate": "Bearer"},
        )
    token = auth.create_access_token(user_id=user["id"], username=user["username"])
    return AuthResponse(access_token=token, user=UserOut(**db.public_user(user)))


@app.get("/auth/me", response_model=UserOut)
def get_me(current_user: dict = Depends(auth.get_current_user)) -> UserOut:
    """Return the authenticated user's profile."""
    return UserOut(**db.public_user(current_user))


# ---------------------------------------------------------------------------
# Protected Event, Reminder, Extract & Sync endpoints
# ---------------------------------------------------------------------------

@app.post("/extract", response_model=EventDraft)
def extract_draft(
    payload: ExtractRequest,
    _current_user: dict = Depends(auth.get_current_user),
) -> EventDraft:
    """Auto-extract an editable event draft from a registration URL or confirmation text."""
    return extract_event(payload.input, default_tz=payload.default_tz)


@app.post("/events", response_model=EventOut, status_code=status.HTTP_201_CREATED)
def create_event(
    payload: EventCreate,
    current_user: dict = Depends(auth.get_current_user),
) -> dict:
    """Save a confirmed event scoped to the authenticated user."""
    try:
        return db.create_event(payload, user_id=current_user["id"])
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.get("/events", response_model=list[EventOut])
def list_events(
    include_past: bool = Query(default=False, description="Include events whose start_time_utc is in the past"),
    current_user: dict = Depends(auth.get_current_user),
) -> list[dict]:
    """List upcoming events for the authenticated user (excluding soft-deleted rows)."""
    return db.list_events(user_id=current_user["id"], include_past=include_past)


@app.patch("/events/{event_id}", response_model=EventOut)
def patch_event(
    event_id: str,
    payload: EventUpdate,
    current_user: dict = Depends(auth.get_current_user),
) -> dict:
    """Update event details/status and recalculate reminders if start_time_utc changes."""
    try:
        updated = db.update_event(event_id, payload, user_id=current_user["id"])
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=f"Invalid timestamp: {exc}") from exc
    if not updated:
        raise HTTPException(status_code=404, detail="Event not found.")
    return updated


@app.delete("/events/{event_id}")
def delete_event(
    event_id: str,
    current_user: dict = Depends(auth.get_current_user),
) -> dict[str, str]:
    """Soft-delete an event (and child reminders) scoped to the authenticated user."""
    deleted = db.soft_delete_event(event_id, user_id=current_user["id"])
    if not deleted:
        raise HTTPException(status_code=404, detail="Event not found.")
    return {"status": "deleted", "id": event_id}


@app.get("/reminders/pending", response_model=list[PendingReminderOut])
def list_pending_reminders(
    within_minutes: int = Query(default=60, ge=0, le=10080),
    include_overdue: bool = Query(default=True),
    current_user: dict = Depends(auth.get_current_user),
) -> list[dict]:
    """Return unfired reminders due now or within `within_minutes` for the authenticated user."""
    return db.get_pending_reminders(
        user_id=current_user["id"],
        within_minutes=within_minutes,
        include_overdue=include_overdue,
    )


@app.post("/reminders/{reminder_id}/snooze")
def snooze_reminder_endpoint(
    reminder_id: str,
    minutes: int = Query(default=10, ge=1, le=1440),
    current_user: dict = Depends(auth.get_current_user),
) -> dict[str, str]:
    """Snooze a reminder owned by the authenticated user."""
    new_trigger = db.snooze_reminder(reminder_id, user_id=current_user["id"], minutes=minutes)
    if not new_trigger:
        raise HTTPException(status_code=404, detail="Reminder not found.")
    return {"id": reminder_id, "trigger_at_utc": new_trigger}


@app.post("/sync", response_model=SyncResponse)
def sync_endpoint(
    payload: SyncRequest,
    current_user: dict = Depends(auth.get_current_user),
) -> SyncResponse:
    """Two-way delta sync using Last-Write-Wins on `updated_at` UTC timestamps."""
    try:
        result = db.sync_delta(
            user_id=current_user["id"],
            last_synced_at=payload.last_synced_at,
            incoming_events=payload.events,
            incoming_reminders=payload.reminders,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=f"Invalid sync payload: {exc}") from exc
    return SyncResponse(**result)
