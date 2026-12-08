"""Unit tests of the session registry: continuity, TTL, capacity, per-session locks."""

from __future__ import annotations

from kcr_ml.application.chat_service import ChatSession
from kcr_ml.application.session_registry import SessionKey, SessionRegistry
from tests.fakes import TODAY, FakeDataSource, ScriptedLlm

USER_ID = 1


class ManualClock:
    """Injectable clock: the tests advance time by hand instead of sleeping."""

    def __init__(self) -> None:
        self.now = 1000.0

    def __call__(self) -> float:
        return self.now


def make_session() -> ChatSession:
    return ChatSession(
        FakeDataSource(today=TODAY),
        ScriptedLlm(),
        today=TODAY,
        history_limit=20,
        max_tool_iterations=5,
        max_table_rows=50,
    )


def make_registry(**kwargs: object) -> tuple[SessionRegistry, ManualClock]:
    """A registry with an injectable clock (defaults: TTL 100 s, cap 2) for tests."""
    clock = ManualClock()
    options: dict[str, object] = {"ttl_seconds": 100.0, "max_sessions": 2, "clock": clock}
    options.update(kwargs)
    registry = SessionRegistry(**options)  # type: ignore[arg-type]
    return registry, clock


def test_same_key_returns_same_session_across_creates() -> None:
    registry, _ = make_registry()
    key: SessionKey = (USER_ID, "conv-1")
    first = registry.get_or_create(key, make_session)
    second = registry.get_or_create(key, make_session)
    assert second is first
    assert len(registry) == 1


def test_different_keys_get_independent_sessions() -> None:
    registry, _ = make_registry(max_sessions=10)
    a = registry.get_or_create((USER_ID, "conv-1"), make_session)
    b = registry.get_or_create((USER_ID, "conv-2"), make_session)
    assert a is not b
    # the user id is part of the key: another user's dialogue is another session
    c = registry.get_or_create((USER_ID + 1, "conv-1"), make_session)
    assert c is not a
    assert len(registry) == 3


def test_ttl_expires_idle_sessions_lazily() -> None:
    registry, clock = make_registry(ttl_seconds=100.0)
    key: SessionKey = (USER_ID, "conv-1")
    original = registry.get_or_create(key, make_session)
    clock.now += 100  # idle exactly TTL seconds: expired
    registry.get_or_create((USER_ID, "conv-2"), make_session)  # the sweep runs on access
    assert len(registry) == 1  # conv-1 was dropped
    recreated = registry.get_or_create(key, make_session)
    assert recreated is not original  # a fresh session, the old history is gone
    assert len(registry) == 2


def test_active_session_is_not_expired() -> None:
    registry, clock = make_registry(ttl_seconds=100.0)
    key: SessionKey = (USER_ID, "conv-1")
    entry = registry.get_or_create(key, make_session)
    clock.now += 60
    assert registry.get_or_create(key, make_session) is entry  # touch refreshes recency
    clock.now += 60  # 120 s since creation, but only 60 s since the last touch
    assert registry.get_or_create(key, make_session) is entry
    assert len(registry) == 1


def test_capacity_cap_evicts_least_recently_active() -> None:
    registry, clock = make_registry(max_sessions=2)
    a = registry.get_or_create((USER_ID, "conv-a"), make_session)
    b = registry.get_or_create((USER_ID, "conv-b"), make_session)
    clock.now += 1
    registry.get_or_create((USER_ID, "conv-a"), make_session)  # conv-a becomes the most recent
    clock.now += 1
    registry.get_or_create((USER_ID, "conv-c"), make_session)  # needs a slot: evicts conv-b (LRU)
    assert len(registry) == 2  # hard cap holds
    assert registry.get_or_create((USER_ID, "conv-a"), make_session) is a  # recent survivor keeps its session
    assert registry.get_or_create((USER_ID, "conv-b"), make_session) is not b  # evicted → fresh session


async def test_per_session_lock_is_shared_and_serializes_turns() -> None:
    registry, _ = make_registry()
    key: SessionKey = (USER_ID, "conv-1")
    entry = registry.get_or_create(key, make_session)
    async with entry.lock:
        # a second connection to the same conversation gets the same session and its busy lock
        other = registry.get_or_create(key, make_session)
        assert other is entry
        assert other.lock is entry.lock
        assert other.lock.locked()
    assert not entry.lock.locked()
