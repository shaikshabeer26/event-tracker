"""Tests for the 3-stage auto-extraction pipeline."""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from backend.app.extractor import extract_event, infer_platform_name


def test_url_extraction_jsonld_event():
    html = """
    <html>
      <head>
        <title>Fallback Title</title>
        <script type="application/ld+json">
        {
          "@context": "https://schema.org",
          "@type": "Event",
          "name": "National AI Hackathon 2027",
          "startDate": "2027-01-20T18:30:00+05:30",
          "endDate": "2027-01-21T18:30:00+05:30",
          "description": "Build practical AI systems in 24 hours.",
          "organizer": {"@type": "Organization", "name": "Unstop Community"}
        }
        </script>
      </head>
      <body><a href="https://meet.google.com/abc-defg-hij">Join</a></body>
    </html>
    """
    draft = extract_event(
        "https://unstop.com/hackathons/national-ai-2027",
        default_tz="Asia/Kolkata",
        html_fetcher=lambda _url: html,
    )
    assert draft.title == "National AI Hackathon 2027"
    assert draft.platform_name == "Unstop"
    assert draft.start_time_utc == "2027-01-20T13:00:00Z"
    assert draft.end_time_utc == "2027-01-21T13:00:00Z"
    assert draft.confidence == "high"
    assert "https://meet.google.com/abc-defg-hij" in draft.meeting_links
    assert draft.needs_review is True


def test_url_extraction_opengraph_fallback():
    html = """
    <html>
      <head>
        <meta property="og:title" content="Devfolio Web3 Sprint" />
        <meta property="og:description" content="Weekend builder sprint." />
      </head>
      <body></body>
    </html>
    """
    draft = extract_event(
        "https://devfolio.co/hackathons/web3-sprint",
        default_tz="Asia/Kolkata",
        html_fetcher=lambda _url: html,
    )
    assert draft.title == "Devfolio Web3 Sprint"
    assert draft.platform_name == "Devfolio"
    assert draft.notes == "Weekend builder sprint."
    assert draft.start_time_utc is None
    assert draft.confidence == "medium"
    assert any("LLM fallback hook" in n for n in draft.confidence_notes)


def test_raw_confirmation_email_ist_to_utc():
    email_text = """
    Subject: Registration Confirmed - Systems Design Workshop
    Hi Developer,
    You're registered for Systems Design Workshop
    Date: 15 Jan 2027, 6:30 PM IST
    Join via Zoom: https://zoom.us/j/1234567890?pwd=abc
    """
    draft = extract_event(email_text, default_tz="Asia/Kolkata")
    assert draft.title is not None and "Systems Design Workshop" in draft.title
    assert draft.platform_name == "Zoom"
    assert draft.registration_url == "https://zoom.us/j/1234567890?pwd=abc"
    assert draft.start_time_utc == "2027-01-15T13:00:00Z"
    assert draft.confidence == "high"
    assert draft.raw_source_text == email_text.strip()


def test_platform_inference():
    assert infer_platform_name("https://www.unstop.com/o/abc") == "Unstop"
    assert infer_platform_name("https://meet.google.com/xyz-uvwx-rst") == "Google Meet"
    assert infer_platform_name("https://teams.microsoft.com/l/meetup-join/123") == "Microsoft Teams"
    assert infer_platform_name("https://lu.ma/my-event") == "Luma"
