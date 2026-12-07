package ru.quard0r.kcrbackend.imports;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import ru.quard0r.kcrbackend.common.PageResponse;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.imports.dto.ClientUpsertCommand;
import ru.quard0r.kcrbackend.imports.dto.ImportClientRowRequest;
import ru.quard0r.kcrbackend.imports.dto.ImportRowResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportSessionDetailResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportSessionResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportSnapshotRowRequest;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRow;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.model.ImportSession;
import ru.quard0r.kcrbackend.imports.model.ImportSessionFile;
import ru.quard0r.kcrbackend.imports.model.ImportSessionStatus;
import ru.quard0r.kcrbackend.imports.model.ImportType;
import ru.quard0r.kcrbackend.imports.parser.ParseIssue;
import ru.quard0r.kcrbackend.imports.parser.ParseResult;
import ru.quard0r.kcrbackend.imports.repository.ImportRowRepository;
import ru.quard0r.kcrbackend.imports.repository.ImportSessionFileRepository;
import ru.quard0r.kcrbackend.imports.repository.ImportSessionRepository;
import ru.quard0r.kcrbackend.users.model.User;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ImportSessionService
{

    private static final Set<ImportRowAction> EDITABLE_ACTIONS =
            Set.of(ImportRowAction.ISSUE, ImportRowAction.SKIPPED, ImportRowAction.UNMATCHED);

    private static final String DEFAULT_FILE_NAME = "import.xlsx";
    private static final int MAX_FILE_NAME_LENGTH = 255;

    private final ClientUpsertService clientUpsertService;
    private final SnapshotImportService snapshotImportService;
    private final ImportSessionRepository importSessionRepository;
    private final ImportSessionFileRepository importSessionFileRepository;
    private final ImportRowRepository importRowRepository;
    private final ImportRowService importRowService;

    @Transactional
    public ImportSessionDetailResponse createClientSession(MultipartFile file, User actor)
    {
        return createSession(ImportType.CLIENTS, file, null, null, actor);
    }

    @Transactional
    public ImportSessionDetailResponse createSnapshotSession(MultipartFile file, LocalDate snapshotDate,
                                                             String reportingPeriod, User actor)
    {
        return createSession(ImportType.SNAPSHOTS, file, snapshotDate, reportingPeriod, actor);
    }

    @Transactional(readOnly = true)
    public PageResponse<ImportSessionResponse> list(ImportSessionStatus status, boolean mine, User actor,
                                                    int page, int size)
    {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<ImportSession> sessions;
        if (mine && status != null)
        {
            sessions = importSessionRepository.findByStatusAndCreatedById(status, actor.getId(), pageRequest);
        }
        else if (mine)
        {
            sessions = importSessionRepository.findByCreatedById(actor.getId(), pageRequest);
        }
        else if (status != null)
        {
            sessions = importSessionRepository.findByStatus(status, pageRequest);
        }
        else
        {
            sessions = importSessionRepository.findAll(pageRequest);
        }
        return PageResponse.from(sessions.map(ImportSessionResponse::from));
    }

    @Transactional(readOnly = true)
    public ImportSessionDetailResponse detail(Long sessionId)
    {
        ImportSession session = importSessionRepository.findById(sessionId)
                .orElseThrow(() -> new DomainException(ErrorCode.IMPORT_SESSION_NOT_FOUND));
        boolean stale = session.getStatus() == ImportSessionStatus.PREVIEWED && computeStale(session);
        return detail(session, stale);
    }

    @Transactional(readOnly = true)
    public PageResponse<ImportRowResponse> rows(Long sessionId, List<ImportRowAction> actions, int page, int size)
    {
        ImportSession session = importSessionRepository.findById(sessionId)
                .orElseThrow(() -> new DomainException(ErrorCode.IMPORT_SESSION_NOT_FOUND));
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "rowNo"));
        Page<ImportRow> rows = actions == null || actions.isEmpty()
                ? importRowRepository.findBySessionIdOrderByRowNoAsc(sessionId, pageRequest)
                : importRowRepository.findBySessionIdAndActionInOrderByRowNoAsc(sessionId, actions, pageRequest);
        return new PageResponse<>(importRowService.toResponses(rows.getContent(), session.getImportType()),
                rows.getNumber(), rows.getSize(), rows.getTotalElements(), rows.getTotalPages());
    }

    @Transactional
    public ImportSessionResponse apply(Long sessionId, User actor)
    {
        ImportSession session = lockedSession(sessionId);
        List<ImportRow> rows = importRowRepository.findBySessionIdOrderByRowNoAsc(sessionId);
        if (session.getImportType() == ImportType.SNAPSHOTS)
        {
            SnapshotImportService.SnapshotImportPlan plan =
                    snapshotImportService.plan(importRowService.readSnapshotCommands(rows));
            if (importRowService.isStale(rows, plan))
            {
                throw new DomainException(ErrorCode.IMPORT_SESSION_STALE);
            }
            snapshotImportService.apply(plan, session.getId(), actor);
        }
        else
        {
            ClientUpsertService.ClientImportPlan plan =
                    clientUpsertService.plan(importRowService.readClientCommands(rows));
            if (importRowService.isStale(rows, plan))
            {
                throw new DomainException(ErrorCode.IMPORT_SESSION_STALE);
            }
            clientUpsertService.apply(plan, session.getId(), actor);
        }
        session.setStatus(ImportSessionStatus.APPLIED);
        session.setAppliedBy(actor);
        session.setAppliedAt(Instant.now());
        return ImportSessionResponse.from(session);
    }

    @Transactional
    public ImportSessionDetailResponse refresh(Long sessionId)
    {
        ImportSession session = lockedSession(sessionId);
        List<ImportRow> rows = importRowRepository.findBySessionIdOrderByRowNoAsc(sessionId);
        if (session.getImportType() == ImportType.SNAPSHOTS)
        {
            importRowService.rewriteClassification(rows,
                    snapshotImportService.plan(importRowService.readSnapshotCommands(rows)));
        }
        else
        {
            importRowService.rewriteClassification(rows,
                    clientUpsertService.plan(importRowService.readClientCommands(rows)));
        }
        importRowService.updateCounters(session, rows);
        session.setPreviewedAt(Instant.now());
        return detail(session, false);
    }

    @Transactional
    public ImportRowResponse updateClientRow(Long sessionId, Long rowId, ImportClientRowRequest request)
    {
        ImportSession session = editableSession(sessionId, ImportType.CLIENTS);
        ImportRow row = editableRow(sessionId, rowId);
        ClientUpsertCommand command = toClientCommand(request);
        assertCodeIsUnusedInSession(sessionId, rowId, command.kcrCode());
        ClientUpsertService.ClientRowPlan entry = clientUpsertService.plan(List.of(command)).rows().get(0);
        removeSiblingIssues(sessionId, row);
        importRowService.rewriteRow(row, entry, command);
        return saveEditedRow(session, row);
    }

    @Transactional
    public ImportRowResponse updateSnapshotRow(Long sessionId, Long rowId, ImportSnapshotRowRequest request)
    {
        ImportSession session = editableSession(sessionId, ImportType.SNAPSHOTS);
        ImportRow row = editableRow(sessionId, rowId);
        if (request.totalDocuments() != null && request.notTransferredDocuments() > request.totalDocuments())
        {
            throw new DomainException(ErrorCode.IMPORT_ROW_COUNTS_INVALID);
        }
        SnapshotCreateCommand command = new SnapshotCreateCommand(request.kcrCode(),
                session.getReportingPeriod(), session.getSnapshotDate(),
                request.totalDocuments(), request.notTransferredDocuments());
        assertCodeIsUnusedInSession(sessionId, rowId, command.kcrCode());
        SnapshotImportService.SnapshotRowPlan entry = snapshotImportService.plan(List.of(command)).rows().get(0);
        removeSiblingIssues(sessionId, row);
        importRowService.rewriteRow(row, entry, command);
        return saveEditedRow(session, row);
    }

    @Transactional
    public ImportSessionResponse discard(Long sessionId, User actor)
    {
        ImportSession session = lockedSession(sessionId);
        session.setStatus(ImportSessionStatus.REJECTED);
        session.setRejectedBy(actor);
        session.setRejectedAt(Instant.now());
        importRowService.deleteRowsAndFile(sessionId);
        return ImportSessionResponse.from(session);
    }

    @Transactional(readOnly = true)
    public ImportSessionFileDownload file(Long sessionId)
    {
        ImportSession session = importSessionRepository.findById(sessionId)
                .orElseThrow(() -> new DomainException(ErrorCode.IMPORT_SESSION_NOT_FOUND));
        ImportSessionFile stored = importSessionFileRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new DomainException(ErrorCode.IMPORT_SESSION_NOT_FOUND));
        return new ImportSessionFileDownload(safeFileName(session.getFileName()), stored.getContent());
    }

    private ImportSessionDetailResponse createSession(ImportType importType, MultipartFile file,
                                                      LocalDate snapshotDate, String reportingPeriod, User actor)
    {
        List<ParseIssue> issues;
        List<String> skippedSheets;
        ClientUpsertService.ClientImportPlan clientPlan = null;
        SnapshotImportService.SnapshotImportPlan snapshotPlan = null;
        if (importType == ImportType.CLIENTS)
        {
            ParseResult<ClientUpsertCommand> parsed = clientUpsertService.parse(file);
            issues = parsed.getIssues();
            skippedSheets = parsed.getSkippedSheets();
            clientPlan = clientUpsertService.plan(parsed.getCommands());
        }
        else
        {
            ParseResult<SnapshotCreateCommand> parsed =
                    snapshotImportService.parse(file, snapshotDate, reportingPeriod);
            issues = parsed.getIssues();
            skippedSheets = parsed.getSkippedSheets();
            snapshotPlan = snapshotImportService.plan(parsed.getCommands());
        }
        byte[] content = readContent(file);
        Instant previewedAt = Instant.now();
        ImportSession session = importSessionRepository.save(ImportSession.builder()
                .importType(importType)
                .status(ImportSessionStatus.PREVIEWED)
                .fileName(safeFileName(file.getOriginalFilename()))
                .fileSize(file.getSize())
                .fileSha256(sha256(content))
                .snapshotDate(snapshotDate)
                .reportingPeriod(reportingPeriod)
                .skippedSheets(skippedSheets)
                .createdBy(actor)
                .createdAt(previewedAt)
                .previewedAt(previewedAt)
                .build());
        List<ImportRow> rows = clientPlan == null
                ? importRowService.createRows(session, snapshotPlan, issues)
                : importRowService.createRows(session, clientPlan, issues);
        importRowService.saveRows(rows);
        importRowService.saveFile(session, content);
        importRowService.updateCounters(session, rows);
        return detail(session, false);
    }

    private ImportSession lockedSession(Long sessionId)
    {
        ImportSession session = importSessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new DomainException(ErrorCode.IMPORT_SESSION_NOT_FOUND));
        if (session.getStatus() == ImportSessionStatus.APPLIED)
        {
            throw new DomainException(ErrorCode.IMPORT_SESSION_ALREADY_APPLIED);
        }
        if (session.getStatus() == ImportSessionStatus.REJECTED)
        {
            throw new DomainException(ErrorCode.IMPORT_SESSION_REJECTED);
        }
        return session;
    }

    private ImportSessionDetailResponse detail(ImportSession session, boolean stale)
    {
        return new ImportSessionDetailResponse(ImportSessionResponse.from(session), stale);
    }

    private boolean computeStale(ImportSession session)
    {
        List<ImportRow> rows = importRowRepository.findBySessionIdOrderByRowNoAsc(session.getId());
        if (session.getImportType() == ImportType.SNAPSHOTS)
        {
            return importRowService.isStale(rows,
                    snapshotImportService.plan(importRowService.readSnapshotCommands(rows)));
        }
        return importRowService.isStale(rows, clientUpsertService.plan(importRowService.readClientCommands(rows)));
    }

    private byte[] readContent(MultipartFile file)
    {
        try
        {
            return file.getBytes();
        }
        catch (IOException e)
        {
            throw new DomainException(ErrorCode.IMPORT_FILE_UNREADABLE);
        }
    }

    private String sha256(byte[] content)
    {
        try
        {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new DomainException(ErrorCode.SHA256_UNAVAILABLE);
        }
    }

    private String safeFileName(String originalName)
    {
        if (originalName == null)
        {
            return DEFAULT_FILE_NAME;
        }
        int lastSeparator = Math.max(originalName.lastIndexOf('/'), originalName.lastIndexOf('\\'));
        String withoutPath = originalName.substring(lastSeparator + 1);
        StringBuilder cleaned = new StringBuilder(withoutPath.length());
        withoutPath.chars()
                .filter(codePoint -> codePoint != '"' && codePoint >= 0x20 && codePoint != 0x7F)
                .forEach(codePoint -> cleaned.append((char) codePoint));
        String trimmed = cleaned.toString().trim();
        if (trimmed.isEmpty())
        {
            return DEFAULT_FILE_NAME;
        }
        return cutToCharBoundary(trimmed);
    }

    private String cutToCharBoundary(String value)
    {
        if (value.length() <= MAX_FILE_NAME_LENGTH)
        {
            return value;
        }
        int end = MAX_FILE_NAME_LENGTH;
        if (Character.isHighSurrogate(value.charAt(end - 1)))
        {
            end--;
        }
        return value.substring(0, end);
    }

    private ImportSession editableSession(Long sessionId, ImportType importType)
    {
        ImportSession session = lockedSession(sessionId);
        if (session.getImportType() != importType)
        {
            throw new DomainException(ErrorCode.IMPORT_ROW_NOT_EDITABLE);
        }
        return session;
    }

    private ImportRow editableRow(Long sessionId, Long rowId)
    {
        ImportRow row = importRowRepository.findBySessionIdAndId(sessionId, rowId)
                .orElseThrow(() -> new DomainException(ErrorCode.IMPORT_ROW_NOT_FOUND));
        if (!EDITABLE_ACTIONS.contains(row.getAction()))
        {
            throw new DomainException(ErrorCode.IMPORT_ROW_NOT_EDITABLE);
        }
        return row;
    }

    private void assertCodeIsUnusedInSession(Long sessionId, Long rowId, String kcrCode)
    {
        if (importRowRepository.existsBySessionIdAndKcrCodeAndActionNotAndIdNot(sessionId, kcrCode,
                ImportRowAction.ISSUE, rowId))
        {
            throw new DomainException(ErrorCode.IMPORT_ROW_KCR_CODE_DUPLICATE);
        }
    }

    private ClientUpsertCommand toClientCommand(ImportClientRowRequest request)
    {
        return ClientUpsertCommand.builder()
                .kcrCode(request.kcrCode())
                .inn(request.inn())
                .kpp(request.kpp())
                .organizationName(request.organizationName())
                .internalId(request.internalId())
                .clientTypes(request.clientTypes())
                .kcrActive(request.kcrActive())
                .kcrBlocked(request.kcrBlocked())
                .tariff(request.tariff())
                .ekbTravelTime(request.ekbTravelTime())
                .manager(request.manager())
                .flags(request.flags())
                .contactPerson(request.contactPerson())
                .contactPhone(request.contactPhone())
                .contactEmail(request.contactEmail())
                .workStartDate(request.workStartDate())
                .build();
    }

    private void removeSiblingIssues(Long sessionId, ImportRow row)
    {
        if (row.getSheet() == null || row.getExcelRow() == null)
        {
            return;
        }
        List<ImportRow> siblings = importRowRepository.findBySessionIdAndSheetAndExcelRowAndActionAndIdNot(
                sessionId, row.getSheet(), row.getExcelRow(), ImportRowAction.ISSUE, row.getId());
        importRowRepository.deleteAll(siblings);
    }

    private ImportRowResponse saveEditedRow(ImportSession session, ImportRow row)
    {
        importRowService.saveRows(List.of(row));
        List<ImportRow> rows = importRowRepository.findBySessionIdOrderByRowNoAsc(session.getId());
        importRowService.updateCounters(session, rows);
        return importRowService.toResponses(List.of(row), session.getImportType()).get(0);
    }

    record ImportSessionFileDownload(String fileName, byte[] content) {
    }
}
