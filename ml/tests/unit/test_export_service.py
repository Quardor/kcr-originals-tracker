"""Unit tests of export table assembly (UC-5) on the seeded universe — the load-all path."""

from __future__ import annotations

from collections.abc import Sequence
from datetime import date

import pytest

from kcr_ml.application.export_service import ExportKind, build_tables
from kcr_ml.domain.model import ClientView, Column, SnapshotView, TabularData
from tests.fakes import TODAY, FakeDataSource


class RecordingExporter:
    """ExcelExporterPort double that captures the tables it is asked to render."""

    def __init__(self) -> None:
        self.exported: list[TabularData] = []

    def export(self, tables: Sequence[TabularData]) -> bytes:
        self.exported.extend(tables)
        return b"xlsx-bytes"


@pytest.fixture
def source() -> FakeDataSource:
    return FakeDataSource(today=TODAY)


async def test_summary_tables_cover_the_whole_directory(source: FakeDataSource) -> None:
    tables = await build_tables(ExportKind.ANALYTICS_SUMMARY, source, today=TODAY)
    assert [table.title for table in tables] == ["Категории динамики", "Этапы работы", "Итоги"]
    totals_rows = dict(tables[2].rows)  # type: ignore[arg-type]
    assert totals_rows["Клиентов всего"] == 10  # scanned = total clients, no cap
    assert totals_rows["С непереданными документами"] == 8
    assert totals_rows["Непереданных документов"] == 121
    assert dict(tables[0].rows)["PERSISTENT"] == 1  # type: ignore[arg-type]


async def test_top_debt_table_rows(source: FakeDataSource) -> None:
    tables = await build_tables(ExportKind.ANALYTICS_TOP_DEBT, source, today=TODAY, limit=10)
    assert len(tables) == 1
    assert [column.key for column in tables[0].columns] == [
        "kcr_code",
        "organization_name",
        "assignee",
        "reporting_period",
        "not_transferred",
        "total",
        "percent",
    ]
    assert len(tables[0].rows) == 8  # every debtor of the universe, no cap
    by_code = {row[0]: row for row in tables[0].rows}
    assert by_code["kcr_0001"][2] is None  # kcr_0001 has no assignee at all
    assert by_code["kcr_0002"][2] == "Морозова А. В."  # the client's assigneeDisplayName


async def test_top_debt_table_keeps_null_assignee_when_display_name_is_null() -> None:
    """A client with an assignee but no displayName yet (pre-backfill) exports null, not a guess."""
    client = ClientView(
        id=7,
        kcr_code="kcr_0007",
        inn="7700000007",
        organization_name="Заря",
        assignee_id=11,  # displayName left null
    )
    snapshot = SnapshotView(
        id=1,
        client_id=7,
        reporting_period="3 кв. 2026",
        snapshot_date=date(2026, 10, 15),
        total_documents=10,
        not_transferred_documents=9,
    )
    source = FakeDataSource(clients=[client], snapshots=[snapshot], today=TODAY)
    tables = await build_tables(ExportKind.ANALYTICS_TOP_DEBT, source, today=TODAY)
    assert tables[0].rows[0][0] == "kcr_0007"
    assert tables[0].rows[0][2] is None


async def test_operators_table_has_unassigned_totals_row(source: FakeDataSource) -> None:
    tables = await build_tables(ExportKind.ANALYTICS_OPERATORS, source, today=TODAY)
    assert tables[0].title == "Нагрузка операторов"
    assert tables[0].rows[-1] == ("— без ответственного (пул)", None, 0)  # unassigned due today
    usernames = {row[0] for row in tables[0].rows[:-1]}
    assert usernames == {"Морозова А. В.", "Волков Д. И."}


async def test_dynamics_table_columns_and_period_rows(source: FakeDataSource) -> None:
    tables = await build_tables(ExportKind.ANALYTICS_DYNAMICS, source, today=TODAY)
    assert tables[0].title == "Динамика по периодам"
    assert [column.key for column in tables[0].columns] == [
        "period",
        "no_debt",
        "first_occurrence",
        "decreasing",
        "unchanged_or_growing",
        "reappeared",
        "persistent",
        "newcomer_risk",
    ]
    assert len(tables[0].rows) == 3  # three reporting periods of the universe


async def test_table_kind_passes_payload_through() -> None:
    table = TabularData(
        title="Готовая таблица",
        columns=(Column(key="a", label="A"), Column(key="b", label="B")),
        rows=((1, "x"),),
    )
    tables = await build_tables(ExportKind.TABLE, FakeDataSource(today=TODAY), table=table, today=TODAY)
    assert tables == [table]


async def test_table_kind_without_payload_is_rejected() -> None:
    with pytest.raises(ValueError, match="table payload is required"):
        await build_tables(ExportKind.TABLE, FakeDataSource(today=TODAY), today=TODAY)
