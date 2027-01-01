"""RFC 9562 UUIDv7 generator (time-ordered unique IDs for local-first sync)."""

from __future__ import annotations

import os
import time
import uuid


def uuid7() -> str:
    """Generate a lowercase RFC 9562 UUIDv7 string."""
    timestamp_ms = time.time_ns() // 1_000_000
    rand_bytes = bytearray(os.urandom(10))

    # 48-bit big-endian Unix epoch timestamp in milliseconds
    value = (timestamp_ms & ((1 << 48) - 1)) << 80

    # 4-bit version (0b0111) + 12-bit rand_a
    rand_a = int.from_bytes(rand_bytes[0:2], "big") & 0x0FFF
    value |= 0x7000 << 64
    value |= rand_a << 64

    # 2-bit variant (0b10) + 62-bit rand_b
    rand_b = int.from_bytes(rand_bytes[2:10], "big") & ((1 << 62) - 1)
    value |= 0x8000_0000_0000_0000
    value |= rand_b

    return str(uuid.UUID(int=value))
