"""Integration: every dependency must be resolvable in the scope of its route.

FastAPI injects ``Request`` into HTTP routes only and ``WebSocket`` into WebSocket
routes only. A dependency typed with the other one is called without its argument
and the route fails with a TypeError before the endpoint body runs; the shared
``HTTPConnection`` type is injected in both scopes.
"""

from __future__ import annotations

from collections.abc import Iterator
from typing import Any

from fastapi.routing import APIRoute, APIWebSocketRoute

from kcr_ml.config import Settings
from kcr_ml.main import create_app


def _routes(application: Any) -> list[Any]:
    """HTTP and WebSocket routes of the app, through the routers it included."""
    found: list[Any] = []
    for entry in application.routes:
        included = getattr(entry, "original_router", None)  # a lazily included router
        if included is not None:
            found.extend(_routes(included))
        elif isinstance(entry, (APIRoute, APIWebSocketRoute)):
            found.append(entry)
    return found


def _dependencies(dependant: Any, seen: set[int] | None = None) -> Iterator[Any]:
    """Every sub-dependency below ``dependant``, each callable once."""
    seen = seen if seen is not None else set()
    for sub in dependant.dependencies:
        if id(sub.call) not in seen:
            seen.add(id(sub.call))
            yield sub
            yield from _dependencies(sub, seen)


def _name(dependant: Any) -> str:
    return f"{dependant.call.__module__}.{dependant.call.__name__}"


def _typed_for_other_scope(route: Any) -> list[str]:
    """Dependencies of ``route`` that ask for the connection of the other scope."""
    other_scope = "websocket_param_name" if isinstance(route, APIRoute) else "request_param_name"
    return sorted(_name(item) for item in _dependencies(route.dependant) if getattr(item, other_scope, None))


def test_dependencies_match_the_scope_of_their_route(settings: Settings) -> None:
    routes = _routes(create_app(settings))
    assert any(isinstance(route, APIWebSocketRoute) for route in routes), (
        "no WebSocket route found: fix the discovery, do not skip the check"
    )
    for route in routes:
        misplaced = _typed_for_other_scope(route)
        assert not misplaced, f"{route.path} is resolved in one scope but depends on {misplaced}"
