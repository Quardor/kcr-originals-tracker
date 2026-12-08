"""Conversation-scoped chat sessions shared across WebSocket connections (§7).

The registry keys live sessions by ``(user_id, conversation_id)``: a reconnect
with the same conversation id continues the dialogue after the previous
connection is long gone. Records expire lazily by TTL (checked on access), the
number of live records never exceeds a hard cap (the least recently active one
is evicted first), and every record carries an ``asyncio.Lock`` serializing its
turns — a second connection riding the same conversation cannot corrupt the
state of a turn that is already in flight.
"""

from __future__ import annotations

import asyncio
import time
from collections.abc import Callable
from dataclasses import dataclass

from kcr_ml.application.chat_service import ChatSession

SessionKey = tuple[int, str]
"""The dialogue owner (user id asserted by kcr-backend) and its client-chosen id."""
Clock = Callable[[], float]


@dataclass(frozen=True, slots=True)
class SessionEntry:
    """One live session plus the lock that serializes its turns."""

    session: ChatSession
    lock: asyncio.Lock


@dataclass(slots=True)
class _Record:
    entry: SessionEntry
    last_active: float


class SessionRegistry:
    """Process-wide store of conversation-keyed chat sessions (in-memory, §7)."""

    def __init__(self, *, ttl_seconds: float, max_sessions: int, clock: Clock = time.monotonic) -> None:
        self._ttl_seconds = ttl_seconds
        self._max_sessions = max_sessions
        self._clock = clock
        self._records: dict[SessionKey, _Record] = {}

    def get_or_create(self, key: SessionKey, factory: Callable[[], ChatSession]) -> SessionEntry:
        """Return the live entry for the key, creating (or recreating) it as needed.

        Expired records are dropped on the way in, and touching a record refreshes
        its recency — the same value drives both the TTL and the capacity eviction.
        """
        now = self._clock()
        self._drop_expired(now)
        record = self._records.get(key)
        if record is None:
            self._make_room()
            record = _Record(SessionEntry(factory(), asyncio.Lock()), now)
            self._records[key] = record
        record.last_active = now
        return record.entry

    def __len__(self) -> int:
        """Number of live records (monitoring and test seam)."""
        return len(self._records)

    def _drop_expired(self, now: float) -> None:
        """Lazy TTL eviction: records idle longer than the TTL are forgotten."""
        expired = [key for key, record in self._records.items() if now - record.last_active >= self._ttl_seconds]
        for key in expired:
            del self._records[key]

    def _make_room(self) -> None:
        """Hard cap on live sessions: evict least recently active records first."""
        while len(self._records) >= self._max_sessions:
            victim = min(self._records, key=lambda key: self._records[key].last_active)
            del self._records[victim]
