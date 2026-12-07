package ru.quard0r.kcrbackend.imports;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.imports.dto.ClientUpsertCommand;
import ru.quard0r.kcrbackend.imports.dto.ImportRowResponse;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRow;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.model.ImportSession;
import ru.quard0r.kcrbackend.imports.model.ImportSessionFile;
import ru.quard0r.kcrbackend.imports.model.ImportType;
import ru.quard0r.kcrbackend.imports.parser.ParseIssue;
import ru.quard0r.kcrbackend.imports.repository.ImportRowRepository;
import ru.quard0r.kcrbackend.imports.repository.ImportSessionFileRepository;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ImportRowService
{

    private final ObjectMapper objectMapper;
    private final ImportRowRepository rowRepository;
    private final ImportSessionFileRepository fileRepository;

    public List<ImportRow> createRows(ImportSession session, ClientUpsertService.ClientImportPlan plan,
                                      List<ParseIssue> issues)
    {
        List<ImportRow> rows = new ArrayList<>();
        int rowNo = 1;
        for (ClientUpsertService.ClientRowPlan entry : plan.rows())
        {
            rows.add(ImportRow.builder()
                    .session(session)
                    .rowNo(rowNo++)
                    .action(entry.action())
                    .kcrCode(entry.command().kcrCode())
                    .targetClientId(entry.target() == null ? null : entry.target().getId())
                    .message(entry.action() == ImportRowAction.SKIPPED ? entry.message() : null)
                    .payload(writePayload(entry.command()))
                    .build());
        }
        addIssueRows(session, rows, issues);
        return rows;
    }

    public List<ImportRow> createRows(ImportSession session, SnapshotImportService.SnapshotImportPlan plan,
                                      List<ParseIssue> issues)
    {
        List<ImportRow> rows = new ArrayList<>();
        int rowNo = 1;
        for (SnapshotImportService.SnapshotRowPlan entry : plan.rows())
        {
            rows.add(ImportRow.builder()
                    .session(session)
                    .rowNo(rowNo++)
                    .action(entry.action())
                    .kcrCode(entry.command().kcrCode())
                    .targetClientId(entry.target() == null ? null : entry.target().getId())
                    .resolvedTotal(entry.resolvedTotal())
                    .payload(writePayload(entry.command()))
                    .build());
        }
        addIssueRows(session, rows, issues);
        return rows;
    }

    public void saveRows(List<ImportRow> rows)
    {
        rowRepository.saveAll(rows);
    }

    public void saveFile(ImportSession session, byte[] content)
    {
        fileRepository.save(ImportSessionFile.builder().session(session).content(content).build());
    }

    public List<ClientUpsertCommand> readClientCommands(List<ImportRow> rows)
    {
        List<ClientUpsertCommand> commands = new ArrayList<>();
        for (ImportRow row : rows)
        {
            if (row.getPayload() != null && row.getAction() != ImportRowAction.ISSUE)
            {
                commands.add(readPayload(row.getPayload(), ClientUpsertCommand.class));
            }
        }
        return commands;
    }

    public List<SnapshotCreateCommand> readSnapshotCommands(List<ImportRow> rows)
    {
        List<SnapshotCreateCommand> commands = new ArrayList<>();
        for (ImportRow row : rows)
        {
            if (row.getPayload() != null && row.getAction() != ImportRowAction.ISSUE)
            {
                commands.add(readPayload(row.getPayload(), SnapshotCreateCommand.class));
            }
        }
        return commands;
    }

    public boolean isStale(List<ImportRow> rows, ClientUpsertService.ClientImportPlan plan)
    {
        List<ImportRow> commandRows = commandRows(rows);
        List<ClientUpsertService.ClientRowPlan> entries = plan.rows();
        if (commandRows.size() != entries.size())
        {
            return true;
        }
        for (int i = 0; i < commandRows.size(); i++)
        {
            ImportRow row = commandRows.get(i);
            ClientUpsertService.ClientRowPlan entry = entries.get(i);
            if (row.getAction() != entry.action()
                    || !Objects.equals(row.getTargetClientId(), targetId(entry.target()))
                    || row.getAction() == ImportRowAction.SKIPPED && !Objects.equals(row.getMessage(), entry.message()))
            {
                return true;
            }
        }
        return false;
    }

    public boolean isStale(List<ImportRow> rows, SnapshotImportService.SnapshotImportPlan plan)
    {
        List<ImportRow> commandRows = commandRows(rows);
        List<SnapshotImportService.SnapshotRowPlan> entries = plan.rows();
        if (commandRows.size() != entries.size())
        {
            return true;
        }
        for (int i = 0; i < commandRows.size(); i++)
        {
            ImportRow row = commandRows.get(i);
            SnapshotImportService.SnapshotRowPlan entry = entries.get(i);
            if (row.getAction() != entry.action()
                    || !Objects.equals(row.getTargetClientId(), targetId(entry.target()))
                    || !Objects.equals(row.getResolvedTotal(), entry.resolvedTotal()))
            {
                return true;
            }
        }
        return false;
    }

    public void rewriteClassification(List<ImportRow> rows, ClientUpsertService.ClientImportPlan plan)
    {
        List<ImportRow> commandRows = commandRows(rows);
        List<ClientUpsertService.ClientRowPlan> entries = plan.rows();
        int limit = Math.min(commandRows.size(), entries.size());
        for (int i = 0; i < limit; i++)
        {
            ImportRow row = commandRows.get(i);
            ClientUpsertService.ClientRowPlan entry = entries.get(i);
            row.setAction(entry.action());
            row.setTargetClientId(targetId(entry.target()));
            row.setMessage(entry.action() == ImportRowAction.SKIPPED ? entry.message() : null);
        }
    }

    public void rewriteClassification(List<ImportRow> rows, SnapshotImportService.SnapshotImportPlan plan)
    {
        List<ImportRow> commandRows = commandRows(rows);
        List<SnapshotImportService.SnapshotRowPlan> entries = plan.rows();
        int limit = Math.min(commandRows.size(), entries.size());
        for (int i = 0; i < limit; i++)
        {
            ImportRow row = commandRows.get(i);
            SnapshotImportService.SnapshotRowPlan entry = entries.get(i);
            row.setAction(entry.action());
            row.setTargetClientId(targetId(entry.target()));
            row.setResolvedTotal(entry.resolvedTotal());
            row.setMessage(null);
        }
    }

    public void rewriteRow(ImportRow row, ClientUpsertService.ClientRowPlan entry, ClientUpsertCommand command)
    {
        row.setAction(entry.action());
        row.setTargetClientId(targetId(entry.target()));
        row.setMessage(entry.action() == ImportRowAction.SKIPPED ? entry.message() : null);
        row.setKcrCode(command.kcrCode());
        row.setResolvedTotal(null);
        row.setSheet(null);
        row.setExcelRow(null);
        row.setExcelColumn(null);
        row.setPayload(writePayload(command));
    }

    public void rewriteRow(ImportRow row, SnapshotImportService.SnapshotRowPlan entry,
                           SnapshotCreateCommand command)
    {
        row.setAction(entry.action());
        row.setTargetClientId(targetId(entry.target()));
        row.setResolvedTotal(entry.resolvedTotal());
        row.setMessage(null);
        row.setKcrCode(command.kcrCode());
        row.setSheet(null);
        row.setExcelRow(null);
        row.setExcelColumn(null);
        row.setPayload(writePayload(command));
    }

    public void updateCounters(ImportSession session, List<ImportRow> rows)
    {
        int createCount = 0;
        int updateCount = 0;
        int unchangedCount = 0;
        int unmatchedCount = 0;
        int issueCount = 0;
        for (ImportRow row : rows)
        {
            switch (row.getAction())
            {
                case CREATE -> createCount++;
                case UPDATE -> updateCount++;
                case UNCHANGED -> unchangedCount++;
                case UNMATCHED -> unmatchedCount++;
                case ISSUE, SKIPPED -> issueCount++;
            }
        }
        session.setRowsTotal(rows.size());
        session.setCreateCount(createCount);
        session.setUpdateCount(updateCount);
        session.setUnchangedCount(unchangedCount);
        session.setUnmatchedCount(unmatchedCount);
        session.setIssueCount(issueCount);
    }

    public List<ImportRowResponse> toResponses(List<ImportRow> rows, ImportType importType)
    {
        List<ImportRowResponse> responses = new ArrayList<>(rows.size());
        for (ImportRow row : rows)
        {
            if (row.getPayload() == null)
            {
                responses.add(ImportRowResponse.from(row));
            }
            else if (row.getAction() == ImportRowAction.ISSUE)
            {
                responses.add(issueResponse(row, importType));
            }
            else if (importType == ImportType.SNAPSHOTS)
            {
                responses.add(ImportRowResponse.from(row,
                        readPayload(row.getPayload(), SnapshotCreateCommand.class)));
            }
            else
            {
                responses.add(ImportRowResponse.from(row,
                        readPayload(row.getPayload(), ClientUpsertCommand.class)));
            }
        }
        return responses;
    }

    private ImportRowResponse issueResponse(ImportRow row, ImportType importType)
    {
        boolean snapshots = importType == ImportType.SNAPSHOTS;
        IssuePayload payload = readIssuePayload(row.getPayload(),
                snapshots ? SnapshotCreateCommand.class : ClientUpsertCommand.class);
        if (snapshots)
        {
            SnapshotCreateCommand command = (SnapshotCreateCommand) payload.command();
            return ImportRowResponse.from(row, command, payload.problemFields());
        }
        ClientUpsertCommand command = (ClientUpsertCommand) payload.command();
        return ImportRowResponse.from(row, command, payload.problemFields());
    }

    @Transactional
    public void deleteRowsAndFile(Long sessionId)
    {
        rowRepository.deleteBySessionId(sessionId);
        fileRepository.deleteBySessionId(sessionId);
    }

    private void addIssueRows(ImportSession session, List<ImportRow> rows, List<ParseIssue> issues)
    {
        for (ParseIssue issue : issues == null ? List.<ParseIssue>of() : issues)
        {
            Object partialCommand = issue.partialCommand();
            rows.add(ImportRow.builder()
                    .session(session)
                    .rowNo(rows.size() + 1)
                    .action(ImportRowAction.ISSUE)
                    .kcrCode(partialCommand == null ? null : kcrCodeOf(partialCommand))
                    .sheet(issue.sheet())
                    .excelRow(issue.row())
                    .excelColumn(issue.column())
                    .message(issue.message())
                    .payload(partialCommand == null ? null
                            : writePayload(new IssuePayload(partialCommand, issue.problemFields())))
                    .build());
        }
    }

    private String kcrCodeOf(Object command)
    {
        if (command instanceof ClientUpsertCommand clientCommand)
        {
            return clientCommand.kcrCode();
        }
        SnapshotCreateCommand snapshotCommand = (SnapshotCreateCommand) command;
        return snapshotCommand.kcrCode();
    }

    private List<ImportRow> commandRows(List<ImportRow> rows)
    {
        List<ImportRow> commandRows = new ArrayList<>(rows.size());
        for (ImportRow row : rows)
        {
            if (row.getPayload() != null && row.getAction() != ImportRowAction.ISSUE)
            {
                commandRows.add(row);
            }
        }
        return commandRows;
    }

    private Long targetId(Client client)
    {
        return client == null ? null : client.getId();
    }

    private String writePayload(Object command)
    {
        try
        {
            return objectMapper.writeValueAsString(command);
        }
        catch (JacksonException e)
        {
            throw new IllegalStateException("Failed to serialize import row payload", e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record IssuePayload(Object command, Map<String, String> problemFields)
    {
    }

    private IssuePayload readIssuePayload(String payload, Class<?> commandType)
    {
        IssuePayload stored = readPayload(payload, IssuePayload.class);
        if (stored.command() == null)
        {
            return new IssuePayload(readPayload(payload, commandType), null);
        }
        return new IssuePayload(objectMapper.convertValue(stored.command(), commandType),
                stored.problemFields());
    }

    private <T> T readPayload(String payload, Class<T> type)
    {
        try
        {
            return objectMapper.readValue(payload, type);
        }
        catch (JacksonException e)
        {
            throw new IllegalStateException("Failed to deserialize import row payload", e);
        }
    }
}
