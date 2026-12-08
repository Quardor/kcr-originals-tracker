package ru.quard0r.kcrbackend.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsDynamicsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsOperatorsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsSummaryResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsTopDebtResponse;
import ru.quard0r.kcrbackend.analytics.dto.ExportRequest;
import ru.quard0r.kcrbackend.analytics.dto.OperatorRow;
import ru.quard0r.kcrbackend.analytics.dto.SheetSpec;
import ru.quard0r.kcrbackend.analytics.dto.TablePayload;
import ru.quard0r.kcrbackend.analytics.model.ExportKind;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AnalyticsExportService
{
    private static final int TOP_DEBT_EXPORT_LIMIT = 10;
    private static final Map<DynamicsCategory, String> DYNAMICS_CATEGORY_LABELS = Map.ofEntries(
            Map.entry(DynamicsCategory.NO_DEBT, "Всё передано"),
            Map.entry(DynamicsCategory.FIRST_OCCURRENCE, "Впервые появились"),
            Map.entry(DynamicsCategory.DECREASING, "Уменьшается"),
            Map.entry(DynamicsCategory.UNCHANGED_OR_GROWING, "Не меняется / растёт"),
            Map.entry(DynamicsCategory.REAPPEARED, "Вернулся после погашения"),
            Map.entry(DynamicsCategory.PERSISTENT, "Сохраняется длительно"),
            Map.entry(DynamicsCategory.NEWCOMER_RISK, "Долг у новичка"));
    private static final Map<WorkStage, String> WORK_STAGE_LABELS = Map.ofEntries(
            Map.entry(WorkStage.NOT_IN_WORK, "Не в работе"),
            Map.entry(WorkStage.IN_POOL, "В общем пуле"),
            Map.entry(WorkStage.FIRST_CALL, "Первый звонок"),
            Map.entry(WorkStage.WAITING_CLIENT_DEADLINE, "Ожидание срока клиента"),
            Map.entry(WorkStage.RECHECK, "Повторная проверка"),
            Map.entry(WorkStage.SECOND_CALL, "Второй звонок"),
            Map.entry(WorkStage.CLAIM_WORK, "Претензионная работа"),
            Map.entry(WorkStage.COMPLETED, "Цикл завершён"));

    private final AnalyticsService analyticsService;
    private final XlsxWriter xlsxWriter;

    public byte[] export(ExportRequest request)
    {
        ExportKind kind = ExportKind.parse(request.kind());
        TablePayload table = validatedTable(request.table());
        return xlsxWriter.write(buildSheets(kind, table));
    }

    private TablePayload validatedTable(TablePayload table)
    {
        if (table == null)
        {
            return null;
        }
        if (table.rowsOrEmpty().size() > ExportRequest.MAX_EXPORT_ROWS)
        {
            throw new DomainException(ErrorCode.VALIDATION_FAILED,
                    "Export payload exceeds " + ExportRequest.MAX_EXPORT_ROWS + " rows");
        }
        for (List<Object> row : table.rowsOrEmpty())
        {
            if (row.size() != table.columns().size())
            {
                throw new DomainException(ErrorCode.VALIDATION_FAILED,
                        "Export row width does not match columns");
            }
        }
        return table;
    }

    private List<SheetSpec> buildSheets(ExportKind kind, TablePayload table)
    {
        return switch (kind)
        {
            case TABLE ->
            {
                if (table == null)
                {
                    throw new DomainException(ErrorCode.VALIDATION_FAILED,
                            "kind='table' requires a table payload");
                }
                yield List.of(tableSheet(table));
            }
            case ANALYTICS_SUMMARY -> summarySheets();
            case ANALYTICS_DYNAMICS -> List.of(dynamicsSheet());
            case ANALYTICS_TOP_DEBT -> List.of(topDebtSheet());
            case ANALYTICS_OPERATORS -> List.of(operatorsSheet());
        };
    }

    private List<SheetSpec> summarySheets()
    {
        AnalyticsSummaryResponse summary = analyticsService.summary();
        SheetSpec categories = SheetSpec.builder()
                .title("Категории динамики")
                .columns(List.of("Категория", "Клиентов"))
                .rows(categoryRows(summary.byDynamicsCategory()))
                .build();
        SheetSpec stages = SheetSpec.builder()
                .title("Этапы работы")
                .columns(List.of("Этап", "Клиентов"))
                .rows(stageRows(summary.byStage()))
                .build();
        SheetSpec totals = SheetSpec.builder()
                .title("Итоги")
                .columns(List.of("Показатель", "Значение"))
                .rows(List.of(
                        List.of("Клиентов всего", summary.totals().clients()),
                        List.of("С непереданными документами", summary.totals().withDebt()),
                        List.of("Непереданных документов", summary.totals().notTransferredDocuments())))
                .build();
        return List.of(categories, stages, totals);
    }

    private static List<List<Object>> categoryRows(Map<DynamicsCategory, Long> byDynamicsCategory)
    {
        List<List<Object>> rows = new ArrayList<>();
        for (DynamicsCategory category : DynamicsCategory.values())
        {
            rows.add(List.of(DYNAMICS_CATEGORY_LABELS.get(category), byDynamicsCategory.get(category)));
        }
        return rows;
    }

    private static List<List<Object>> stageRows(Map<WorkStage, Long> byStage)
    {
        List<List<Object>> rows = new ArrayList<>();
        for (WorkStage stage : WorkStage.values())
        {
            rows.add(List.of(WORK_STAGE_LABELS.get(stage), byStage.get(stage)));
        }
        return rows;
    }

    private SheetSpec dynamicsSheet()
    {
        AnalyticsDynamicsResponse dynamics = analyticsService.dynamics();
        List<String> columns = new ArrayList<>();
        columns.add("Период");
        for (DynamicsCategory category : DynamicsCategory.values())
        {
            columns.add(category.name().replace('_', ' '));
        }
        List<List<Object>> rows = new ArrayList<>();
        for (Map<String, Object> seriesRow : dynamics.series())
        {
            List<Object> row = new ArrayList<>();
            row.add(seriesRow.get("period"));
            for (DynamicsCategory category : DynamicsCategory.values())
            {
                row.add(seriesRow.get(category.name()));
            }
            rows.add(row);
        }
        return SheetSpec.builder()
                .title("Динамика по периодам")
                .columns(columns)
                .rows(rows)
                .build();
    }

    private SheetSpec topDebtSheet()
    {
        AnalyticsTopDebtResponse topDebt = analyticsService.topDebt(TOP_DEBT_EXPORT_LIMIT);
        List<List<Object>> rows = new ArrayList<>();
        for (var item : topDebt.items())
        {
            List<Object> row = new ArrayList<>();
            row.add(item.kcrCode());
            row.add(item.organizationName());
            row.add(item.assigneeDisplayName());
            row.add(item.reportingPeriod());
            row.add(item.notTransferredDocuments());
            row.add(item.totalDocuments());
            row.add(item.percentNotTransferred());
            rows.add(row);
        }
        return SheetSpec.builder()
                .title("Топ по доле непереданных")
                .columns(List.of("Код KCR", "Организация", "Ответственный", "Период", "Непередано", "Всего",
                        "% непередано"))
                .rows(rows)
                .build();
    }

    private SheetSpec operatorsSheet()
    {
        AnalyticsOperatorsResponse operators = analyticsService.operators();
        List<List<Object>> rows = new ArrayList<>();
        for (OperatorRow operator : operators.operators())
        {
            List<Object> row = new ArrayList<>();
            row.add(operator.displayName());
            row.add(operator.inWork());
            row.add(operator.dueToday());
            rows.add(row);
        }
        List<Object> unassignedRow = new ArrayList<>();
        unassignedRow.add("— без ответственного (пул)");
        unassignedRow.add(null);
        unassignedRow.add(operators.totals().dueTodayUnassigned());
        rows.add(unassignedRow);
        return SheetSpec.builder()
                .title("Нагрузка операторов")
                .columns(List.of("Оператор", "В работе", "Сегодня к контакту"))
                .rows(rows)
                .build();
    }

    private static SheetSpec tableSheet(TablePayload table)
    {
        return SheetSpec.builder()
                .title(table.title())
                .columns(table.columns())
                .rows(table.rowsOrEmpty())
                .build();
    }
}
