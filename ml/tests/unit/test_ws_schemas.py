"""Unit tests of the WS chat frame schemas (§7): conversation_id validation."""

from __future__ import annotations

import pytest
from pydantic import ValidationError

from kcr_ml.api.schemas.ws import WsUserMessage


@pytest.mark.parametrize("conversation_id", ["conv-1", "AbC_123-456", "a", "x" * 64])
def test_conversation_id_accepts_valid_values(conversation_id: str) -> None:
    frame = {"type": "user_message", "content": "вопрос", "conversation_id": conversation_id}
    message = WsUserMessage.model_validate(frame)
    assert message.conversation_id == conversation_id


@pytest.mark.parametrize(
    "conversation_id",
    [
        "",  # empty
        "x" * 65,  # too long (65 > 64)
        "has space",
        "привет",  # cyrillic is outside [A-Za-z0-9_-]
        "dot.dot",
        "slash/slash",
        "plus+plus",
    ],
)
def test_conversation_id_rejects_invalid_values(conversation_id: str) -> None:
    with pytest.raises(ValidationError):
        WsUserMessage.model_validate({"type": "user_message", "content": "вопрос", "conversation_id": conversation_id})


def test_conversation_id_is_optional() -> None:
    message = WsUserMessage.model_validate({"type": "user_message", "content": "вопрос"})
    assert message.conversation_id is None
