# Design System — Event Registration Tracker

A strictly **light-themed**, crisp, utilitarian design system shared across the Phase 1 web test harness and future native Android (Material 3) and Windows (Fluent / WinUI) clients.

## Aesthetic Direction
- **Tone:** Paper-calm, schedule-focused, trustworthy. Like a well-printed agenda paired with a crisp desktop utility—never a dark dashboard, never cluttered with decoration.
- **Hierarchy:** Time and platform identity come first. Users open this app with one question: *"What starts soon, and which site do I click to join?"*
- **Accessibility Floor:** WCAG AA (4.5:1+ contrast on all text), 44x44px minimum touch targets on mobile/clickable controls, visible keyboard focus rings, `prefers-reduced-motion` respected, SVG icons instead of emojis.

---

## 1. Color Tokens (Light Mode Only Default)

| Token | Hex | Role |
|---|---|---|
| `--color-bg` | `#F8FAFC` | App canvas background (paper white) |
| `--color-surface` | `#FFFFFF` | Cards, capture composer, modal/drawer surfaces |
| `--color-surface-subtle` | `#F1F5F9` | Hover fills, input backgrounds, pill badges |
| `--color-border` | `#E2E8F0` | Structural hairline dividers & card borders |
| `--color-border-strong` | `#CBD5E1` | Focused/active input borders |
| `--color-text` | `#0F172A` | Primary headings & event titles (slate ink, contrast > 16:1) |
| `--color-text-secondary` | `#475569` | Dates, platform names, helper copy (contrast > 7:1) |
| `--color-text-muted` | `#64748B` | Captions, placeholders, timestamps (contrast > 4.6:1) |
| `--color-primary` | `#2563EB` | Primary actions, active links, focus ring |
| `--color-primary-hover` | `#1D4ED8` | Hover/pressed state for primary actions |
| `--color-primary-soft` | `#EFF6FF` | Soft tint for selected states & time highlight pills |
| `--color-success` | `#1A7F5A` | `attended` status & confirmed save feedback |
| `--color-success-soft` | `#E6F5EF` | Soft tint for `attended` / high-confidence badge |
| `--color-warning` | `#B45309` | Upcoming reminder alert / needs-review draft field |
| `--color-warning-soft` | `#FEF3E2` | Soft tint for draft warnings & snooze state |
| `--color-danger` | `#B42318` | `missed` / `cancelled` / destructive delete |
| `--color-danger-soft` | `#FDECEC` | Soft tint for error banners & cancelled badge |

> Dark mode is explicitly **off** by default for Phase 1. Future phases may offer an opt-in theme toggle without altering semantic token names.

---

## 2. Typography

- **Primary Sans:** `Plus Jakarta Sans` (fallback: `Inter`, `Segoe UI`, `Roboto`, system-ui) — clean geometric warmth with strong legibility at small schedule sizes.
- **Numerals:** `font-variant-numeric: tabular-nums` on all dates, countdowns, and reminder times so rows align vertically.
- **Type Scale:**
  - Page Title: `1.5rem` (24px) / weight `700` / line-height `1.25` / tracking `-0.02em`
  - Section Heading: `1rem` (16px) / weight `600` / line-height `1.4`
  - Card Title: `1.0625rem` (17px) / weight `600` / line-height `1.35`
  - Body / Input: `0.9375rem` (15px) / weight `400` / line-height `1.5`
  - Meta / Badge / Timestamp: `0.8125rem` (13px) / weight `500` / line-height `1.35`

Line length cap: `<= 72ch` for notes, confirmation previews, and empty-state guidance.

---

## 3. Spacing, Radius & Elevation

- **Spacing Scale (4px base):** `4, 8, 12, 16, 20, 24, 32, 40, 48px`
- **Container Max Width:** `920px` (centered single-column agenda with generous side breathing room on desktop; full-width `16px` gutter on mobile)
- **Border Radius:**
  - Inputs / buttons: `8px`
  - Event cards / panels: `12px`
  - Pills / status badges: `9999px`
- **Elevation:** Minimal crisp borders (`1px solid var(--color-border)`) as the primary separator. Soft shadow only on elevated draft confirmation card or active modal: `0 8px 24px rgba(22, 32, 42, 0.08)`.

---

## 4. Card Hierarchy & Layout

### Capture Composer (Top of Page)
- Single obvious input box: *"Paste a registration link or confirmation email"*
- Primary CTA: **Extract event** (active voice, never "Submit")
- Result immediately reveals an inline **Draft Review Card** (soft elevated surface with `--color-primary-soft` left accent bar) showing:
  - Editable `title`, `platform_name`, `start_time` (in user's timezone, default `Asia/Kolkata`), `registration_url`, `notes`
  - Confidence indicator (plain text: e.g., `High confidence`, `Needs start time`)
  - 1-tap primary action: **Save event** (+ default reminders at 24h, 1h, 15m) and secondary **Discard**

### Event Agenda Card
Structured for 1-second scanning:
1. **Top Row:** Time block (`tabular-nums`, e.g., `Sat, 10 Jan · 18:30 IST`) + subtle status pill (`registered`, `attended`, `missed`, `cancelled`)
2. **Primary Row:** Event title (left-aligned, `17px` semibold)
3. **Meta Row:** Platform badge (e.g., `Unstop`, `Devfolio`, `Zoom`) + reminder summary (`Reminders: 24h, 1h, 15m`)
4. **Action Row:** Primary text/outline button **Open link** (opens `registration_url`), compact status selector, and quiet **Delete** action (soft-delete)

---

## 5. Native Platform Mapping (Phases 2 & 3)
- **Android (Material 3):** Map `--color-bg` → `surface`, `--color-surface` → `surfaceContainerLowest`, `--color-primary` → `primary`, reminder actions use `AlarmManager.setExactAndAllowWhileIdle` with a notification action button labeled **Open Registration Link**.
- **Windows (WinUI / Toast):** Map tokens to Light theme brushes (`Mica`/`SolidBackgroundFillColorBase`), Toast buttons labeled **Open Link** and **Snooze 10m**.

---

## 6. Interaction & Copy Principles
- Active voice for buttons and toasts (`Extract event`, `Save event`, `Event saved`, `Delete`, `Event removed`).
- Never rely on color alone for status: always pair status tints with explicit text labels.
- Empty states give a direct next step (e.g., *"No upcoming events yet. Paste a registration URL or confirmation message above to track your first one."*).
- Motion: subtle `150ms–200ms ease-out` transitions for expanding the draft card and feedback banners; disabled under `prefers-reduced-motion: reduce`.
