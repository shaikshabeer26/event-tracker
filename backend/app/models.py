"""Pydantic schemas for Auth, Events, Reminders, Extraction, and Delta Sync."""

from __future__ import annotations

from typing import Literal, Optional

from pydantic import BaseModel, Field

EventStatus = Literal["registered", "attended", "missed", "cancelled"]
DEFAULT_REMINDER_OFFSETS = (1440, 60, 15)


# ---------------------------------------------------------------------------
# Auth schemas
# ---------------------------------------------------------------------------

class AuthCredentials(BaseModel):
    username: str = Field(..., min_length=3, max_length=64, description="Unique username (case-insensitive)")
    password: str = Field(..., min_length=6, max_length=128, description="Account password")


class UserOut(BaseModel):
    id: str
    username: str
    created_at: str
    updated_at: str


class AuthResponse(BaseModel):
    access_token: str
    token_type: str = "bearer"
    user: UserOut


# ---------------------------------------------------------------------------
# Extraction schemas
# ---------------------------------------------------------------------------

class ExtractRequest(BaseModel):
    input: str = Field(..., min_length=1, description="Registration URL or raw confirmation email/message text")
    default_tz: str = Field(default="Asia/Kolkata", description="IANA timezone name for naive date/time values")


class EventDraft(BaseModel):
    title: Optional[str] = None
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    start_time_utc: Optional[str] = None
    end_time_utc: Optional[str] = None
    original_tz: str = "Asia/Kolkata"
    raw_source_text: Optional[str] = None
    notes: Optional[str] = None
    meeting_links: list[str] = Field(default_factory=list)
    extraction_stage: str = "none"
    confidence: Literal["high", "medium", "low"] = "low"
    confidence_notes: list[str] = Field(default_factory=list)
    needs_review: bool = True


# ---------------------------------------------------------------------------
# Events & Reminders schemas
# ---------------------------------------------------------------------------

class ReminderOut(BaseModel):
    id: str
    user_id: Optional[str] = None
    event_id: str
    offset_minutes: int
    trigger_at_utc: str
    is_fired: int
    updated_at: str
    deleted_at: Optional[str] = None


class PendingReminderOut(ReminderOut):
    event_title: str
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    event_start_time_utc: str


class EventCreate(BaseModel):
    id: Optional[str] = Field(default=None, description="Optional client-generated UUIDv7")
    title: str = Field(..., min_length=1)
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    start_time_utc: str = Field(..., min_length=1, description="ISO-8601 timestamp (UTC or local with tz/original_tz)")
    end_time_utc: Optional[str] = None
    original_tz: str = "Asia/Kolkata"
    status: EventStatus = "registered"
    raw_source_text: Optional[str] = None
    notes: Optional[str] = None
    reminder_offsets: Optional[list[int]] = Field(
        default=None,
        description="Minutes before start_time_utc. Defaults to [1440, 60, 15].",
    )


class EventUpdate(BaseModel):
    title: Optional[str] = Field(default=None, min_length=1)
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    start_time_utc: Optional[str] = None
    end_time_utc: Optional[str] = None
    original_tz: Optional[str] = None
    status: Optional[EventStatus] = None
    notes: Optional[str] = None


class EventOut(BaseModel):
    id: str
    user_id: Optional[str] = None
    title: str
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    start_time_utc: str
    end_time_utc: Optional[str] = None
    original_tz: str
    status: EventStatus
    raw_source_text: Optional[str] = None
    notes: Optional[str] = None
    updated_at: str
    deleted_at: Optional[str] = None
    reminders: list[ReminderOut] = Field(default_factory=list)


# ---------------------------------------------------------------------------
# Delta Sync schemas (Last-Write-Wins)
# ---------------------------------------------------------------------------

class SyncEventItem(BaseModel):
    id: str
    title: str
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    start_time_utc: str
    end_time_utc: Optional[str] = None
    original_tz: str = "Asia/Kolkata"
    status: EventStatus = "registered"
    raw_source_text: Optional[str] = None
    notes: Optional[str] = None
    updated_at: str
    deleted_at: Optional[str] = None


class SyncReminderItem(BaseModel):
    id: str
    event_id: str
    offset_minutes: int
    trigger_at_utc: str
    is_fired: int = 0
    updated_at: str
    deleted_at: Optional[str] = None


class SyncRequest(BaseModel):
    last_synced_at: Optional[str] = Field(
        default=None,
        description="ISO-8601 UTC timestamp of previous successful sync, or null for initial full pull.",
    )
    events: list[SyncEventItem] = Field(default_factory=list)
    reminders: list[SyncReminderItem] = Field(default_factory=list)


class SyncResponse(BaseModel):
    server_time: str
    events: list[SyncEventItem] = Field(default_factory=list)
    reminders: list[SyncReminderItem] = Field(default_factory=list)
