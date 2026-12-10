package ru.quard0r.kcrbackend.analytics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsDynamicsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsOperatorsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsOperatorsTotals;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsSummaryResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsSummaryTotals;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsTopDebtResponse;
import ru.quard0r.kcrbackend.analytics.dto.ExportRequest;
import ru.quard0r.kcrbackend.analytics.dto.OperatorRow;
import ru.quard0r.kcrbackend.analytics.dto.SheetSpec;
import ru.quard0r.kcrbackend.analytics.dto.TablePayload;
import ru.quard0r.kcrbackend.analytics.dto.TopDebtItem;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

@ExtendWith(MockitoExtension.class)
class AnalyticsExportServiceTest {
    @Mock
    private AnalyticsService analyticsService;

    @Mock
    private XlsxWriter xlsxWriter;

    @InjectMocks
    private AnalyticsExportService analyticsExportService;

    @Captor
    private ArgumentCaptor<List<SheetSpec>> sheetsCaptor;

    @Test
    void summaryExportBuildsThreeSheetsWithRussianLabels() {
        when(analyticsService.summary()).thenReturn(summary());
        when(xlsxWriter.write(ArgumentMatchers.any())).thenReturn(new byte[0]);

        analyticsExportService.export(request("analytics_summary", null));

        verify(xlsxWriter).write(sheetsCaptor.capture());
        List<SheetSpec> sheets = sheetsCaptor.getValue();
        assertEquals(3, sheets.size());
        assertEquals("Категории динамики", sheets.get(0).title());
        assertEquals(List.of("Категория", "Клиентов"), sheets.get(0).columns());
        assertEquals("Всё передано", sheets.get(0).rows().get(0).get(0));
        assertEquals("Не меняется / растёт", sheets.get(0).rows().get(3).get(0));
        assertEquals("Этапы работы", sheets.get(1).title());
        assertEquals("Не в работе", sheets.get(1).rows().get(0).get(0));
        assertEquals("Цикл завершён", sheets.get(1).rows().get(7).get(0));
        assertEquals("Итоги", sheets.get(2).title());
        assertEquals(List.of("Показатель", "Значение"), sheets.get(2).columns());
        assertEquals("Клиентов всего", sheets.get(2).rows().get(0).get(0));
        assertEquals("С непереданными документами", sheets.get(2).rows().get(1).get(0));
        assertEquals("Непереданных документов", sheets.get(2).rows().get(2).get(0));
    }

    @Test
    void dynamicsExportBuildsPeriodSheetWithSpaceSeparatedKeys() {
        when(analyticsService.dynamics()).thenReturn(dynamics());
        when(xlsxWriter.write(ArgumentMatchers.any())).thenReturn(new byte[0]);

        analyticsExportService.export(request("analytics_dynamics", null));

        verify(xlsxWriter).write(sheetsCaptor.capture());
        List<SheetSpec> sheets = sheetsCaptor.getValue();
        assertEquals(1, sheets.size());
        assertEquals("Динамика по периодам", sheets.get(0).title());
        assertEquals(
                List.of(
                        "Период",
                        "NO DEBT",
                        "FIRST OCCURRENCE",
                        "DECREASING",
                        "UNCHANGED OR GROWING",
                        "REAPPEARED",
                        "PERSISTENT",
                        "NEWCOMER RISK"),
                sheets.get(0).columns());
        assertEquals(
                List.of("2026-11", 1L, 0L, 0L, 0L, 0L, 0L, 0L),
                sheets.get(0).rows().get(0));
    }

    @Test
    void topDebtExportUsesFixedLimitAndReportColumns() {
        when(analyticsService.topDebt(10)).thenReturn(topDebt());
        when(xlsxWriter.write(ArgumentMatchers.any())).thenReturn(new byte[0]);

        analyticsExportService.export(request("analytics_top_debt", null));

        verify(analyticsService).topDebt(10);
        verify(xlsxWriter).write(sheetsCaptor.capture());
        List<SheetSpec> sheets = sheetsCaptor.getValue();
        assertEquals(1, sheets.size());
        assertEquals("Топ по доле непереданных", sheets.get(0).title());
        assertEquals(
                List.of("Код KCR", "Организация", "Ответственный", "Период", "Непередано", "Всего", "% непередано"),
                sheets.get(0).columns());
        List<Object> expectedRow = new ArrayList<>();
        expectedRow.add("C0001");
        expectedRow.add("Организация");
        expectedRow.add(null);
        expectedRow.add("2026-12");
        expectedRow.add(2);
        expectedRow.add(8);
        expectedRow.add(25.0);
        assertEquals(expectedRow, sheets.get(0).rows().get(0));
    }

    @Test
    void operatorsExportAppendsUnassignedPoolRow() {
        when(analyticsService.operators()).thenReturn(operators());
        when(xlsxWriter.write(ArgumentMatchers.any())).thenReturn(new byte[0]);

        analyticsExportService.export(request("analytics_operators", null));

        verify(xlsxWriter).write(sheetsCaptor.capture());
        List<SheetSpec> sheets = sheetsCaptor.getValue();
        assertEquals(1, sheets.size());
        assertEquals("Нагрузка операторов", sheets.get(0).title());
        assertEquals(
                List.of("Оператор", "В работе", "Сегодня к контакту"),
                sheets.get(0).columns());
        assertEquals(2, sheets.get(0).rows().size());
        List<Object> expectedUnassignedRow = new ArrayList<>();
        expectedUnassignedRow.add("— без ответственного (пул)");
        expectedUnassignedRow.add(null);
        expectedUnassignedRow.add(2L);
        assertEquals(expectedUnassignedRow, sheets.get(0).rows().get(1));
    }

    @Test
    void tableExportPassesPayloadThrough() {
        when(xlsxWriter.write(ArgumentMatchers.any())).thenReturn(new byte[] {1, 2, 3});
        TablePayload payload = TablePayload.builder()
                .title("Выборка")
                .columns(List.of("Код", "Доля"))
                .rows(List.of(List.of("C0001", 25.0), List.of("C0002", "=1+1")))
                .build();
        ExportRequest request = request("table", payload);

        byte[] content = analyticsExportService.export(request);

        verify(xlsxWriter).write(sheetsCaptor.capture());
        assertEquals(1, sheetsCaptor.getValue().size());
        assertEquals("Выборка", sheetsCaptor.getValue().get(0).title());
        assertEquals(List.of("Код", "Доля"), sheetsCaptor.getValue().get(0).columns());
        assertEquals(payload.rowsOrEmpty(), sheetsCaptor.getValue().get(0).rows());
        verifyNoAnalyticsCalls();
        assertEquals(3, content.length);
    }

    @Test
    void exportRejectsInvalidRequestsBeforeRendering() {
        DomainException unknownKind = assertThrows(
                DomainException.class, () -> analyticsExportService.export(request("analytics_unknown", null)));
        DomainException missingTable =
                assertThrows(DomainException.class, () -> analyticsExportService.export(request("table", null)));
        DomainException widthMismatch = assertThrows(
                DomainException.class,
                () -> analyticsExportService.export(request(
                        "table",
                        TablePayload.builder()
                                .title("Выборка")
                                .columns(List.of("Код", "Доля"))
                                .rows(List.of(List.of("C0001")))
                                .build())));
        DomainException tooManyRows = assertThrows(
                DomainException.class,
                () -> analyticsExportService.export(request(
                        "table",
                        TablePayload.builder()
                                .title("Выборка")
                                .columns(List.of("Код"))
                                .rows(tooManyRows())
                                .build())));

        assertEquals(ErrorCode.INVALID_REQUEST_PARAMETER, unknownKind.getErrorCode());
        assertEquals(ErrorCode.VALIDATION_FAILED, missingTable.getErrorCode());
        assertEquals(ErrorCode.VALIDATION_FAILED, widthMismatch.getErrorCode());
        assertEquals(ErrorCode.VALIDATION_FAILED, tooManyRows.getErrorCode());
        verify(xlsxWriter, never()).write(ArgumentMatchers.any());
        verifyNoAnalyticsCalls();
    }

    private void verifyNoAnalyticsCalls() {
        verify(analyticsService, never()).summary();
        verify(analyticsService, never()).dynamics();
        verify(analyticsService, never()).topDebt(ArgumentMatchers.anyInt());
        verify(analyticsService, never()).operators();
    }

    private static ExportRequest request(String kind, TablePayload table) {
        return ExportRequest.builder().kind(kind).table(table).build();
    }

    private static List<List<Object>> tooManyRows() {
        List<List<Object>> rows = new ArrayList<>();
        for (int index = 0; index <= ExportRequest.MAX_EXPORT_ROWS; index++) {
            rows.add(List.of("C" + index));
        }
        return rows;
    }

    private static AnalyticsSummaryResponse summary() {
        Map<DynamicsCategory, Long> byCategory = new EnumMap<>(DynamicsCategory.class);
        for (DynamicsCategory category : DynamicsCategory.values()) {
            byCategory.put(category, 0L);
        }
        byCategory.put(DynamicsCategory.NO_DEBT, 1L);
        Map<WorkStage, Long> byStage = new EnumMap<>(WorkStage.class);
        for (WorkStage stage : WorkStage.values()) {
            byStage.put(stage, 0L);
        }
        return AnalyticsSummaryResponse.from(new AnalyticsSummaryTotals(1, 0, 0), byCategory, byStage);
    }

    private static AnalyticsDynamicsResponse dynamics() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("period", "2026-11");
        for (DynamicsCategory category : DynamicsCategory.values()) {
            row.put(category.name(), category == DynamicsCategory.NO_DEBT ? 1L : 0L);
        }
        return AnalyticsDynamicsResponse.from(List.of(row));
    }

    private static AnalyticsTopDebtResponse topDebt() {
        TopDebtItem item = TopDebtItem.builder()
                .kcrCode("C0001")
                .organizationName("Организация")
                .assigneeDisplayName(null)
                .reportingPeriod("2026-12")
                .snapshotDate(LocalDate.of(2026, 12, 5))
                .notTransferredDocuments(2)
                .totalDocuments(8)
                .percentNotTransferred(25.0)
                .build();
        return AnalyticsTopDebtResponse.from(List.of(item));
    }

    private static AnalyticsOperatorsResponse operators() {
        OperatorRow operator = new OperatorRow(1L, "Оператор", 3, 1);
        AnalyticsOperatorsTotals totals = new AnalyticsOperatorsTotals(3, 5, 3, 2);
        return AnalyticsOperatorsResponse.from(List.of(operator), totals);
    }
}
