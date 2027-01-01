"""3-stage auto-extraction pipeline for URLs and raw confirmation messages.

Stage 1: URL metadata (JSON-LD Event, OpenGraph tags, <title>, domain -> platform_name)
Stage 2: Regex + dateparser (URLs, Zoom/Meet/Teams links, email patterns, IST/local -> UTC)
Stage 3: LLM fallback hook (strict JSON schema stub for future API key integration)
"""

from __future__ import annotations

import json
import re
from datetime import datetime, timezone
from typing import Any, Callable, Optional
from urllib.parse import urlparse
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

import dateparser
import httpx
from bs4 import BeautifulSoup
from dateparser.search import search_dates

from .models import EventDraft

URL_RE = re.compile(r"https?://[^\s<>\"')]+", re.IGNORECASE)
MEETING_LINK_RE = re.compile(
    r"https?://(?:[\w.-]*zoom\.us|meet\.google\.com|teams\.microsoft\.com|teams\.live\.com)/[^\s<>\"')]+",
    re.IGNORECASE,
)

PLATFORM_MAP = {
    "unstop.com": "Unstop",
    "devfolio.co": "Devfolio",
    "zoom.us": "Zoom",
    "meet.google.com": "Google Meet",
    "teams.microsoft.com": "Microsoft Teams",
    "teams.live.com": "Microsoft Teams",
    "lu.ma": "Luma",
    "luma.com": "Luma",
    "eventbrite.com": "Eventbrite",
    "eventbrite.in": "Eventbrite",
    "meetup.com": "Meetup",
    "hackerrank.com": "HackerRank",
    "hackerearth.com": "HackerEarth",
    "mlh.io": "MLH",
    "konfhub.com": "KonfHub",
    "townscript.com": "Townscript",
}

LLM_EXTRACTION_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "title": {"type": ["string", "null"]},
        "platform_name": {"type": ["string", "null"]},
        "registration_url": {"type": ["string", "null"]},
        "start_time_utc": {"type": ["string", "null"], "description": "ISO-8601 UTC ending with Z"},
        "end_time_utc": {"type": ["string", "null"], "description": "ISO-8601 UTC ending with Z"},
        "original_tz": {"type": "string", "default": "Asia/Kolkata"},
        "notes": {"type": ["string", "null"]},
    },
    "required": ["title", "start_time_utc"],
    "additionalProperties": False,
}

# Common explicit title patterns in confirmation emails/messages
TITLE_PATTERNS = [
    re.compile(r"(?:you(?:'|’)?re|you are|successfully)\s+(?:registered|confirmed|enrolled)\s+for\s*[:\-]?\s*(.+)", re.IGNORECASE),
    re.compile(r"(?:registration confirmed\s*[:\-–—]\s*)(.+)", re.IGNORECASE),
    re.compile(r"(?:event|webinar|workshop|hackathon)\s*[:\-]\s*(.+)", re.IGNORECASE),
    re.compile(r"subject\s*:\s*(?:registration confirmed\s*[:\-–—]\s*|reminder\s*[:\-–—]\s*)?(.+)", re.IGNORECASE),
]

# Explicit date/time label lines in confirmation emails
DATE_LINE_RE = re.compile(
    r"(?:when|date(?:\s*&|\s+and)?\s*time|starts?(?:\s+at|\s+on)?|date|time)\s*[:\-]\s*(.+)",
    re.IGNORECASE,
)

# Normalize ambiguous abbreviations before passing to dateparser
TZ_ABBR_NORMALIZE = [
    (re.compile(r"\bIST\b"), "+05:30"),
    (re.compile(r"\bUTC\b"), "+00:00"),
    (re.compile(r"\bGMT\b"), "+00:00"),
]


def _safe_zoneinfo(tz_name: str) -> timezone | ZoneInfo:
    try:
        return ZoneInfo(tz_name)
    except ZoneInfoNotFoundError:
        return timezone.utc


def _to_utc_z(dt: datetime, default_tz: str = "Asia/Kolkata") -> str:
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=_safe_zoneinfo(default_tz))
    return dt.astimezone(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def _clean_url(url: str) -> str:
    return url.rstrip(".,;:!?]>")


def is_single_url(text: str) -> bool:
    stripped = text.strip()
    return bool(re.fullmatch(r"https?://\S+", stripped, re.IGNORECASE))


def infer_platform_name(url: Optional[str]) -> Optional[str]:
    if not url:
        return None
    try:
        host = (urlparse(url).hostname or "").lower().removeprefix("www.")
    except ValueError:
        return None
    if not host:
        return None
    if host in PLATFORM_MAP:
        return PLATFORM_MAP[host]
    for domain, label in PLATFORM_MAP.items():
        if host.endswith("." + domain):
            return label
    parts = host.split(".")
    base = parts[-2] if len(parts) >= 2 else parts[0]
    return base.replace("-", " ").title() if base else None


def _normalize_date_text(text: str) -> str:
    normalized = text.strip()
    # Replace middle dot / bullet / "at" separators that sometimes confuse dateparser
    normalized = normalized.replace("·", " ").replace("|", " ")
    for pattern, offset in TZ_ABBR_NORMALIZE:
        normalized = pattern.sub(offset, normalized)
    return normalized


def _parse_datetime_string(raw: str, default_tz: str = "Asia/Kolkata") -> Optional[str]:
    if not raw or not raw.strip():
        return None
    cleaned = raw.strip()
    # First try strict ISO-8601
    try:
        iso_candidate = cleaned[:-1] + "+00:00" if cleaned.endswith("Z") else cleaned
        dt = datetime.fromisoformat(iso_candidate)
        return _to_utc_z(dt, default_tz=default_tz)
    except ValueError:
        pass

    normalized = _normalize_date_text(cleaned)
    settings = {
        "TIMEZONE": default_tz,
        "RETURN_AS_TIMEZONE_AWARE": True,
        "PREFER_DATES_FROM": "future",
    }
    dt = dateparser.parse(normalized, settings=settings)
    if dt:
        return _to_utc_z(dt, default_tz=default_tz)
    return None


def _find_event_jsonld(node: Any) -> Optional[dict[str, Any]]:
    if isinstance(node, list):
        for item in node:
            found = _find_event_jsonld(item)
            if found:
                return found
    elif isinstance(node, dict):
        node_type = node.get("@type")
        if node_type == "Event" or (isinstance(node_type, list) and "Event" in node_type):
            return node
        graph = node.get("@graph")
        if graph:
            return _find_event_jsonld(graph)
    return None


def parse_html_metadata(html: str, url: str, default_tz: str = "Asia/Kolkata") -> dict[str, Any]:
    """Extract Event metadata from HTML (JSON-LD, OpenGraph, <title>)."""
    soup = BeautifulSoup(html, "html.parser")
    result: dict[str, Any] = {
        "title": None,
        "platform_name": infer_platform_name(url),
        "registration_url": _clean_url(url),
        "start_time_utc": None,
        "end_time_utc": None,
        "notes": None,
        "notes_log": [],
        "stage_hits": [],
    }

    # 1a. JSON-LD @type: Event
    for script in soup.find_all("script", attrs={"type": re.compile(r"application/ld\+json", re.IGNORECASE)}):
        content = script.string or script.get_text()
        if not content or not content.strip():
            continue
        try:
            data = json.loads(content)
        except json.JSONDecodeError:
            continue
        event_obj = _find_event_jsonld(data)
        if event_obj:
            if event_obj.get("name"):
                result["title"] = str(event_obj["name"]).strip()
            if event_obj.get("startDate"):
                parsed_start = _parse_datetime_string(str(event_obj["startDate"]), default_tz=default_tz)
                if parsed_start:
                    result["start_time_utc"] = parsed_start
            if event_obj.get("endDate"):
                parsed_end = _parse_datetime_string(str(event_obj["endDate"]), default_tz=default_tz)
                if parsed_end:
                    result["end_time_utc"] = parsed_end
            if event_obj.get("description"):
                desc = re.sub(r"\s+", " ", str(event_obj["description"])).strip()
                result["notes"] = desc[:300]
            if isinstance(event_obj.get("organizer"), dict) and event_obj["organizer"].get("name"):
                result["notes_log"].append(f"Organizer: {event_obj['organizer']['name']}")
            result["stage_hits"].append("json-ld")
            break

    # 1b. OpenGraph fallback
    og_title = soup.find("meta", property="og:title") or soup.find("meta", attrs={"name": "og:title"})
    if not result["title"] and og_title and og_title.get("content"):
        result["title"] = og_title["content"].strip()
        result["stage_hits"].append("og:title")

    og_desc = soup.find("meta", property="og:description") or soup.find("meta", attrs={"name": "og:description"})
    if not result["notes"] and og_desc and og_desc.get("content"):
        result["notes"] = re.sub(r"\s+", " ", og_desc["content"]).strip()[:300]
        result["stage_hits"].append("og:description")

    # 1c. <title> fallback
    if not result["title"] and soup.title and soup.title.string:
        result["title"] = soup.title.string.strip()
        result["stage_hits"].append("html-title")

    return result


def fetch_url_html(url: str, timeout: float = 5.0) -> str:
    headers = {
        "User-Agent": "Mozilla/5.0 (compatible; EventRegistrationTracker/1.0)",
        "Accept": "text/html,application/xhtml+xml",
    }
    with httpx.Client(timeout=timeout, follow_redirects=True) as client:
        resp = client.get(url, headers=headers)
        resp.raise_for_status()
        return resp.text


def _extract_title_from_text(text: str) -> Optional[str]:
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        for pat in TITLE_PATTERNS:
            match = pat.search(line)
            if match:
                candidate = match.group(1).strip(" .!|:-")
                # Trim trailing clause like "on Jan 10" or "scheduled for..."
                candidate = re.split(r"\s+(?:scheduled for|starting on|on\s+\d{1,2}\s+[A-Za-z]+)\b", candidate, maxsplit=1)[0].strip()
                if len(candidate) >= 3:
                    return candidate[:140]
    # Fallback: first non-greeting, non-URL line
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.lower().startswith(("hi ", "hello ", "dear ", "thanks", "regards", "http")):
            continue
        if len(line) >= 4:
            return line[:140]
    return None


def _extract_start_time_from_text(text: str, default_tz: str = "Asia/Kolkata") -> Optional[str]:
    # Prefer labeled date/time lines first
    for raw_line in text.splitlines():
        match = DATE_LINE_RE.search(raw_line.strip())
        if match:
            candidate = match.group(1).strip()
            # Handle combined "Date: 15 Jan 2027" + "Time: 6:30 PM IST" on separate lines later
            parsed = _parse_datetime_string(candidate, default_tz=default_tz)
            if parsed:
                return parsed

    # If separate Date: and Time: lines exist, combine them
    date_part = None
    time_part = None
    for raw_line in text.splitlines():
        stripped = raw_line.strip()
        dm = re.match(r"^date\s*[:\-]\s*(.+)$", stripped, re.IGNORECASE)
        tm = re.match(r"^(?:start\s+)?time\s*[:\-]\s*(.+)$", stripped, re.IGNORECASE)
        if dm:
            date_part = dm.group(1).strip()
        if tm:
            time_part = tm.group(1).strip()
    if date_part and time_part:
        combined = _parse_datetime_string(f"{date_part} {time_part}", default_tz=default_tz)
        if combined:
            return combined

    # General dateparser.search_dates fallback across full normalized text
    normalized = _normalize_date_text(text)
    settings = {
        "TIMEZONE": default_tz,
        "RETURN_AS_TIMEZONE_AWARE": True,
        "PREFER_DATES_FROM": "future",
    }
    found = search_dates(normalized, settings=settings)
    if found:
        for _, dt in found:
            if dt:
                return _to_utc_z(dt, default_tz=default_tz)
    return None


def extract_with_llm_fallback(text: str) -> Optional[dict[str, Any]]:
    """Stage 3 stub: plug in an LLM API call here when Stages 1 & 2 miss title/start_time_utc.

    Expected return format matches `LLM_EXTRACTION_SCHEMA`.
    Returns None in Phase 1 (no external API key required).
    """
    _ = (text, LLM_EXTRACTION_SCHEMA)
    return None


def extract_event(
    raw_input: str,
    default_tz: str = "Asia/Kolkata",
    html_fetcher: Optional[Callable[[str], str]] = None,
) -> EventDraft:
    """Run the 3-stage extraction pipeline and return an editable EventDraft."""
    text = raw_input.strip()
    confidence_notes: list[str] = []
    stages_used: list[str] = []

    title: Optional[str] = None
    platform_name: Optional[str] = None
    registration_url: Optional[str] = None
    start_time_utc: Optional[str] = None
    end_time_utc: Optional[str] = None
    notes: Optional[str] = None
    meeting_links: list[str] = []

    fetcher = html_fetcher or fetch_url_html

    # Stage 1: URL Metadata
    if is_single_url(text):
        registration_url = _clean_url(text)
        platform_name = infer_platform_name(registration_url)
        stages_used.append("stage1_url_metadata")
        try:
            html = fetcher(registration_url)
            meta = parse_html_metadata(html, registration_url, default_tz=default_tz)
            title = meta.get("title") or title
            platform_name = meta.get("platform_name") or platform_name
            start_time_utc = meta.get("start_time_utc") or start_time_utc
            end_time_utc = meta.get("end_time_utc") or end_time_utc
            notes = meta.get("notes") or notes
            if meta.get("stage_hits"):
                confidence_notes.append(f"URL metadata parsed via: {', '.join(meta['stage_hits'])}.")
            if meta.get("notes_log"):
                confidence_notes.extend(meta["notes_log"])
            # Also scan fetched HTML text for meeting links
            found_meetings = [_clean_url(m) for m in MEETING_LINK_RE.findall(html)]
            if found_meetings:
                meeting_links = list(dict.fromkeys(found_meetings))
        except Exception as exc:
            confidence_notes.append(f"Could not fetch URL metadata ({type(exc).__name__}); inferred platform from domain.")
    else:
        # Stage 2: Regex / dateparser on raw confirmation text
        stages_used.append("stage2_regex_dateparser")
        all_urls = [_clean_url(u) for u in URL_RE.findall(text)]
        found_meetings = [_clean_url(m) for m in MEETING_LINK_RE.findall(text)]
        meeting_links = list(dict.fromkeys(found_meetings))

        if all_urls:
            # Prefer meeting link or first URL as registration link
            registration_url = meeting_links[0] if meeting_links else all_urls[0]
            platform_name = infer_platform_name(registration_url)
            confidence_notes.append(f"Found {len(all_urls)} URL(s); inferred platform '{platform_name}'.")

        title = _extract_title_from_text(text)
        if title:
            confidence_notes.append("Extracted event title from confirmation text.")

        start_time_utc = _extract_start_time_from_text(text, default_tz=default_tz)
        if start_time_utc:
            confidence_notes.append(f"Parsed start time using timezone '{default_tz}'.")

        # If text contains a Zoom/Meet/Teams keyword without an explicit URL
        if not platform_name:
            lowered = text.lower()
            for keyword, label in [
                ("unstop", "Unstop"),
                ("devfolio", "Devfolio"),
                ("google meet", "Google Meet"),
                ("zoom", "Zoom"),
                ("microsoft teams", "Microsoft Teams"),
                ("eventbrite", "Eventbrite"),
                ("luma", "Luma"),
            ]:
                if keyword in lowered:
                    platform_name = label
                    confidence_notes.append(f"Detected platform '{label}' from message text.")
                    break

    # Stage 3: LLM Fallback Hook (runs only if missing title or start_time_utc)
    if not title or not start_time_utc:
        llm_result = extract_with_llm_fallback(text)
        if llm_result:
            stages_used.append("stage3_llm_fallback")
            title = title or llm_result.get("title")
            platform_name = platform_name or llm_result.get("platform_name")
            registration_url = registration_url or llm_result.get("registration_url")
            start_time_utc = start_time_utc or llm_result.get("start_time_utc")
            end_time_utc = end_time_utc or llm_result.get("end_time_utc")
            notes = notes or llm_result.get("notes")
            confidence_notes.append("Filled missing fields using LLM fallback.")
        else:
            missing = []
            if not title:
                missing.append("title")
            if not start_time_utc:
                missing.append("start_time_utc")
            confidence_notes.append(
                f"Missing {', '.join(missing)}. Stage 3 LLM fallback hook is ready for API key configuration."
            )

    if title and start_time_utc:
        confidence = "high"
    elif title or start_time_utc:
        confidence = "medium"
    else:
        confidence = "low"

    return EventDraft(
        title=title,
        platform_name=platform_name,
        registration_url=registration_url,
        start_time_utc=start_time_utc,
        end_time_utc=end_time_utc,
        original_tz=default_tz,
        raw_source_text=None if is_single_url(text) else text,
        notes=notes,
        meeting_links=meeting_links,
        extraction_stage=" + ".join(stages_used) if stages_used else "none",
        confidence=confidence,
        confidence_notes=confidence_notes,
        needs_review=True,
    )
