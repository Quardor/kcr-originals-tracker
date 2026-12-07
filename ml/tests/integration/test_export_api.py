"""Integration: xlsx export endpoint (UC-5)."""

from __future__ import annotations

import io
import zipfile

from fastapi.testclient import TestClient
from openpyxl import load_workbook

XLSX_MAGIC = b"PK"


def test_export_analytics_summary(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post("/api/v1/ai/export/xlsx", json={"kind": "analytics_summary"}, headers=admin_headers)
    assert response.status_code == 200
    assert response.headers["content-type"].startswith(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    )
    assert "attachment" in response.headers["content-disposition"]
    assert response.content[:2] == XLSX_MAGIC
    with zipfile.ZipFile(io.BytesIO(response.content)) as book:
        assert len(book.namelist()) >= 3  # one sheet per table + workbook parts


def test_export_table_payload_roundtrip(client: TestClient, admin_headers: dict[str, str]) -> None:
    payload = {
        "kind": "table",
        "table": {
            "title": "Приоритетная выборка",
            "columns": ["Код KCR", "Организация", "Балл"],
            "rows": [["kcr_0001", "Альфа-Сервис", 43], ["kcr_0010", "Ладога", 32]],
        },
    }
    response = client.post("/api/v1/ai/export/xlsx", json=payload, headers=admin_headers)
    assert response.status_code == 200
    assert response.content[:2] == XLSX_MAGIC


def test_export_table_kind_requires_payload(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post("/api/v1/ai/export/xlsx", json={"kind": "table"}, headers=admin_headers)
    assert response.status_code == 400
    assert response.json()["code"] == "VALIDATION_FAILED"


def test_export_row_width_mismatch_rejected(client: TestClient, admin_headers: dict[str, str]) -> None:
    payload = {
        "kind": "table",
        "table": {"title": "X", "columns": ["a", "b"], "rows": [[1]]},
    }
    response = client.post("/api/v1/ai/export/xlsx", json=payload, headers=admin_headers)
    assert response.status_code == 400


def test_export_neutralizes_formula_injection(client: TestClient, admin_headers: dict[str, str]) -> None:
    """П. 57: строки, начинающиеся с =, +, -, @, TAB, CR, не становятся формулами в xlsx."""
    payload = {
        "kind": "table",
        "table": {
            "title": "Инъекционный пейлоад",
            "columns": ["=Опасная колонка", "Организация", "Долг"],
            "rows": [
                ["=1+1", "Альфа-Сервис", -5],
                ["+79001234567", "-абсолютный долг", 12],
                ["@KCR", "\tтабуляция в начале", 30],
                ["\rперенос в начале", "Ладога", 7],
            ],
        },
    }
    response = client.post("/api/v1/ai/export/xlsx", json=payload, headers=admin_headers)
    assert response.status_code == 200

    book = load_workbook(io.BytesIO(response.content))
    sheet = book.worksheets[0]

    # Header cell (also client-controlled for kind='table') stored as text, not a formula.
    header = sheet["A1"]
    assert header.data_type == "s"
    assert header.value == "'=Опасная колонка"

    # Every dangerous leading character is neutralized with the OWASP single-quote prefix.
    dangerous = {"A2": "'=1+1", "A3": "'+79001234567", "A4": "'@KCR", "B3": "'-абсолютный долг"}
    for address, expected in dangerous.items():
        cell = sheet[address]
        assert cell.data_type == "s"
        assert isinstance(cell.value, str)
        assert cell.value == expected
        assert not cell.value.startswith("=")
    for address in ("A5", "B4"):  # TAB- and CR-leading: text cells too, exact chars may be XML-normalized
        cell = sheet[address]
        assert cell.data_type == "s"
        assert isinstance(cell.value, str)
        assert cell.value.startswith("'")
        assert not cell.value.startswith("=")

    # Ordinary strings keep their value; negative and positive numbers stay numeric.
    plain = sheet["B2"]
    assert plain.value == "Альфа-Сервис"
    assert plain.data_type == "s"
    for address, expected in {"C2": -5, "C3": 12, "C4": 30}.items():
        numeric = sheet[address]
        assert numeric.value == expected
        assert numeric.data_type == "n"
