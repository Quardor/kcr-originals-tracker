package ru.quard0r.kcrbackend.imports;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class ImportApiIntegrationTest {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"");
    private static final String CYRILLIC_FILE_NAME = "импорт клиентов.xlsx";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private final Set<String> usedKcrCodes = new LinkedHashSet<>();

    private final Set<String> createdUsernames = new LinkedHashSet<>();

    private final Set<Long> trackedSessionIds = new LinkedHashSet<>();

    private static int suffixCounter = 0;

    @AfterEach
    void cleanUpCreatedData() {
        List<Long> userIds = selectIds("SELECT id FROM users WHERE username IN (%s)", createdUsernames);
        Set<Long> sessionIds = new LinkedHashSet<>(trackedSessionIds);
        sessionIds.addAll(userIds);
        deleteWhereIn("DELETE FROM import_row WHERE session_id IN (%s)", sessionIds);
        deleteWhereIn("DELETE FROM import_session_file WHERE session_id IN (%s)", sessionIds);
        deleteWhereIn("DELETE FROM import_session WHERE id IN (%s)", sessionIds);
        List<Long> clientIds = selectIds("SELECT id FROM clients WHERE kcr_code IN (%s)", usedKcrCodes);
        deleteWhereIn("DELETE FROM claims WHERE client_id IN (%s)", clientIds);
        deleteWhereIn("DELETE FROM call_list_items WHERE client_id IN (%s)", clientIds);
        deleteWhereIn("DELETE FROM document_transfer_snapshots WHERE client_id IN (%s)", clientIds);
        deleteWhereIn("DELETE FROM client_events WHERE client_id IN (%s)", clientIds);
        deleteWhereIn("DELETE FROM client_events WHERE author_id IN (%s)", userIds);
        deleteWhereIn("DELETE FROM clients WHERE id IN (%s)", clientIds);
        deleteWhereIn("DELETE FROM refresh_tokens WHERE user_id IN (%s)", userIds);
        deleteWhereIn("DELETE FROM users WHERE id IN (%s)", userIds);
        usedKcrCodes.clear();
        createdUsernames.clear();
        trackedSessionIds.clear();
    }

    @Test
    void clientPreviewCreatesSessionAndApplyByIdWritesClientsEventsAndRejectsSecondApply() throws Exception {
        String suffix = uniqueSuffix();
        String existingCode = "ITZ" + suffix;
        String newCode = "NBW" + suffix;
        String incompleteCode = "NWS" + suffix;
        String adminUsername = "itimp-adm-" + suffix;
        String adminToken = registerAndLogin(adminUsername, true);
        Long existingId = insertClient(existingCode, "123456789012", "Old Name");
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(existingCode, "New Name", null, "Импорт М."),
                new ClientSheetRow(newCode, "New Org", "0987654321", null),
                new ClientSheetRow(incompleteCode, null, null, null)));

        MvcResult preview = previewClients(adminToken, workbook, "клиенты.xlsx");
        long sessionId = readSessionId(preview);
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.id").value((int) sessionId))
                .andExpect(jsonPath("$.session.importType").value("CLIENTS"))
                .andExpect(jsonPath("$.session.status").value("PREVIEWED"))
                .andExpect(jsonPath("$.session.createdByDisplayName").value(adminUsername))
                .andExpect(jsonPath("$.session.rowsTotal").value(3))
                .andExpect(jsonPath("$.session.createCount").value(1))
                .andExpect(jsonPath("$.session.updateCount").value(1))
                .andExpect(jsonPath("$.session.unmatchedCount").value(0))
                .andExpect(jsonPath("$.session.issueCount").value(1))
                .andExpect(jsonPath("$.stale").value(false));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andExpect(jsonPath("$.content[0].rowNo").value(1))
                .andExpect(jsonPath("$.content[0].action").value("UPDATE"))
                .andExpect(jsonPath("$.content[0].kcrCode").value(existingCode))
                .andExpect(jsonPath("$.content[0].targetClientId").value(existingId.intValue()))
                .andExpect(jsonPath("$.content[0].organizationName").value("New Name"))
                .andExpect(jsonPath("$.content[1].action").value("CREATE"))
                .andExpect(jsonPath("$.content[1].kcrCode").value(newCode))
                .andExpect(jsonPath("$.content[2].action").value("SKIPPED"))
                .andExpect(jsonPath("$.content[2].message", containsString("cannot be created")));

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) sessionId))
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.appliedByDisplayName").value(adminUsername));
        assertEquals("New Name", organizationName(existingCode));
        assertEquals("123456789012", inn(existingCode));
        assertEquals("Импорт М.", manager(existingCode));
        assertEquals("0987654321", inn(newCode));
        assertFalse(clientExists(incompleteCode));
        Long newId = clientIdByCode(newCode);
        assertEquals(
                List.of("Импорт клиентов (загрузка №" + sessionId
                        + "): обновлён (изменены: наименование, ФИО менеджера)"),
                importEventComments(existingId));
        assertEquals(List.of("Импорт клиентов (загрузка №" + sessionId + "): создан"), importEventComments(newId));

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_ALREADY_APPLIED"));

        mockMvc.perform(multipart("/api/v1/import/clients")
                        .file(new MockMultipartFile("file", workbook))
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void snapshotPreviewStoresDateAndPeriodAndApplyByIdCreatesSnapshotsKeepingUnmatchedRows() throws Exception {
        String suffix = uniqueSuffix();
        String matchedCode = "SNP" + suffix;
        String unmatchedCode = "UNK" + suffix;
        String adminToken = registerAndLogin("itsnp-adm-" + suffix, true);
        Long clientId = insertClient(matchedCode, "1234567890", "Snapshot Org");
        insertSnapshot(clientId, "1 кв 2026", LocalDate.of(2026, 4, 10), 96, 25);
        byte[] workbook = snapshotWorkbook(matchedCode, unmatchedCode, "Лист1");

        MvcResult preview = previewSnapshots(adminToken, workbook, "срезы.xlsx", "2026-10-20", "1 кв 2026");
        long sessionId = readSessionId(preview);
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.importType").value("SNAPSHOTS"))
                .andExpect(jsonPath("$.session.status").value("PREVIEWED"))
                .andExpect(jsonPath("$.session.snapshotDate").value("2026-10-20"))
                .andExpect(jsonPath("$.session.reportingPeriod").value("1 кв 2026"))
                .andExpect(jsonPath("$.session.rowsTotal").value(2))
                .andExpect(jsonPath("$.session.createCount").value(1))
                .andExpect(jsonPath("$.session.unmatchedCount").value(1));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("CREATE"))
                .andExpect(jsonPath("$.content[0].targetClientId").value(clientId.intValue()))
                .andExpect(jsonPath("$.content[0].totalInFile").value(nullValue()))
                .andExpect(jsonPath("$.content[0].totalResolved").value(96))
                .andExpect(jsonPath("$.content[0].notTransferred").value(4))
                .andExpect(jsonPath("$.content[1].action").value("UNMATCHED"))
                .andExpect(jsonPath("$.content[1].kcrCode").value(unmatchedCode));

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        assertEquals(
                "1 кв 2026",
                jdbcTemplate.queryForObject(
                        "SELECT reporting_period FROM document_transfer_snapshots "
                                + "WHERE client_id = ? AND snapshot_date = '2026-10-20'",
                        String.class,
                        clientId));
        assertEquals(
                96,
                jdbcTemplate.queryForObject(
                        "SELECT total_documents FROM document_transfer_snapshots "
                                + "WHERE client_id = ? AND snapshot_date = '2026-10-20'",
                        Integer.class,
                        clientId));
        assertEquals(
                4,
                jdbcTemplate.queryForObject(
                        "SELECT not_transferred_documents FROM document_transfer_snapshots "
                                + "WHERE client_id = ? AND snapshot_date = '2026-10-20'",
                        Integer.class,
                        clientId));
        assertEquals(2, snapshotCountForClient(clientId));
        assertFalse(clientExists(unmatchedCode));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows?action=UNMATCHED")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].action").value("UNMATCHED"))
                .andExpect(jsonPath("$.content[0].kcrCode").value(unmatchedCode));
    }

    @Test
    void staleSessionApplyIsRejectedWithoutWritesAndRefreshRecomputesRowsToApply() throws Exception {
        String suffix = uniqueSuffix();
        String newCode = "NBW" + suffix;
        String adminToken = registerAndLogin("itstl-adm-" + suffix, true);
        byte[] workbook = clientWorkbook(List.of(new ClientSheetRow(newCode, "Fresh Org", "0987654321", null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));
        Long insertedId = insertClient(newCode, "111111111111", "Direct Org");

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_STALE"));
        assertEquals("Direct Org", organizationName(newCode));
        assertEquals(List.of(), importEventComments(insertedId));
        assertEquals(
                "CREATE",
                jdbcTemplate.queryForObject(
                        "SELECT action FROM import_row WHERE session_id = ? AND kcr_code = ?",
                        String.class,
                        sessionId,
                        newCode));
        assertEquals(
                0,
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM import_row WHERE session_id = ? AND target_client_id IS NOT NULL",
                        Integer.class,
                        sessionId));

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/refresh")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.session.updateCount").value(1))
                .andExpect(jsonPath("$.session.createCount").value(0));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].action").value("UPDATE"))
                .andExpect(jsonPath("$.content[0].targetClientId").value(insertedId.intValue()));

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        assertEquals("Fresh Org", organizationName(newCode));
    }

    @Test
    void discardRejectsSessionAndRemovesRowsAndFileBlockingApplyAndRefresh() throws Exception {
        String suffix = uniqueSuffix();
        String adminToken = registerAndLogin("itdsc-adm-" + suffix, true);
        byte[] workbook =
                clientWorkbook(List.of(new ClientSheetRow("NBW" + suffix, "Discard Org", "0987654321", null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/discard")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", empty()))
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/file")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_REJECTED"));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/refresh")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_REJECTED"));
    }

    @Test
    void rowsEndpointPaginatesByRowNoAndFiltersBySingleAndCombinedActions() throws Exception {
        String suffix = uniqueSuffix();
        String updateCode = "ITZ" + suffix;
        String createCodeA = "NBW" + suffix;
        String createCodeB = "NCW" + suffix;
        String incompleteCode = "NWS" + suffix;
        String adminToken = registerAndLogin("itrow-adm-" + suffix, true);
        insertClient(updateCode, "123456789012", "Old Name");
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(updateCode, "New Name", null, null),
                new ClientSheetRow(createCodeA, "Org A", "0987654321", null),
                new ClientSheetRow(createCodeB, "Org B", "0123456789", null),
                new ClientSheetRow(incompleteCode, null, null, null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));

        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .param("page", "0")
                        .param("size", "2")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].rowNo").value(1))
                .andExpect(jsonPath("$.content[1].rowNo").value(2))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .param("page", "1")
                        .param("size", "2")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].rowNo").value(3))
                .andExpect(jsonPath("$.content[1].rowNo").value(4));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows?action=CREATE")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].rowNo").value(2))
                .andExpect(jsonPath("$.content[1].rowNo").value(3))
                .andExpect(jsonPath("$.totalElements").value(2));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows?action=ISSUE,SKIPPED")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].rowNo").value(4))
                .andExpect(jsonPath("$.content[0].action").value("SKIPPED"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void sessionsListOrdersNewestFirstAndFiltersByStatusAndMine() throws Exception {
        String suffix = uniqueSuffix();
        String adminOne = "itlst-a1-" + suffix;
        String adminTwo = "itlst-a2-" + suffix;
        String tokenOne = registerAndLogin(adminOne, true);
        String tokenTwo = registerAndLogin(adminTwo, true);
        byte[] workbookOne = clientWorkbook(List.of(new ClientSheetRow("NBW" + suffix, "Org One", "0987654321", null)));
        byte[] workbookThree =
                clientWorkbook(List.of(new ClientSheetRow("NCW" + suffix, "Org Three", "0123456789", null)));
        byte[] snapshotWorkbook = snapshotWorkbook("SNP" + suffix, "UNK" + suffix, "Лист1");

        long first = readSessionId(previewClients(tokenOne, workbookOne, "клиенты.xlsx"));
        Thread.sleep(20);
        long second =
                readSessionId(previewSnapshots(tokenTwo, snapshotWorkbook, "срезы.xlsx", "2026-11-01", "1 кв 2026"));
        Thread.sleep(20);
        long third = readSessionId(previewClients(tokenOne, workbookThree, "клиенты.xlsx"));

        mockMvc.perform(get("/api/v1/import/sessions").header("Authorization", "Bearer " + tokenOne))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(greaterThanOrEqualTo(3)))
                .andExpect(jsonPath("$.content[0].id").value((int) third))
                .andExpect(jsonPath("$.content[1].id").value((int) second))
                .andExpect(jsonPath("$.content[2].id").value((int) first));
        mockMvc.perform(get("/api/v1/import/sessions")
                        .param("mine", "true")
                        .header("Authorization", "Bearer " + tokenTwo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value((int) second));
        mockMvc.perform(post("/api/v1/import/sessions/" + second + "/apply")
                        .header("Authorization", "Bearer " + tokenTwo))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/import/sessions")
                        .param("mine", "true")
                        .param("status", "APPLIED")
                        .header("Authorization", "Bearer " + tokenTwo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value((int) second));
        mockMvc.perform(get("/api/v1/import/sessions")
                        .param("mine", "true")
                        .param("status", "PREVIEWED")
                        .header("Authorization", "Bearer " + tokenOne))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].id").value((int) third))
                .andExpect(jsonPath("$.content[1].id").value((int) first));
    }

    @Test
    void fileDownloadReturnsExactUploadedBytesWithDispositionHeadersAndDisappearsAfterDiscard() throws Exception {
        String suffix = uniqueSuffix();
        String adminToken = registerAndLogin("itfile-adm-" + suffix, true);
        byte[] workbook = clientWorkbook(List.of(new ClientSheetRow("NBW" + suffix, "File Org", "0987654321", null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, CYRILLIC_FILE_NAME));

        MvcResult download = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/file")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", startsWith("attachment")))
                .andExpect(header().string("Content-Disposition", containsString("filename*=UTF-8''")))
                .andReturn();
        assertArrayEquals(workbook, download.getResponse().getContentAsByteArray());

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/discard")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/file")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_NOT_FOUND"));
    }

    @Test
    void operatorReceivesForbiddenOnEverySessionEndpointAndOnBothPreviews() throws Exception {
        String suffix = uniqueSuffix();
        String adminToken = registerAndLogin("itacc-adm-" + suffix, true);
        String operatorToken = registerAndLogin("itacc-op-" + suffix, false);
        byte[] workbook = clientWorkbook(List.of(new ClientSheetRow("NBW" + suffix, "Org", "0987654321", null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));

        mockMvc.perform(get("/api/v1/import/sessions").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/file")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/refresh")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/discard")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/import/clients/preview")
                        .file(new MockMultipartFile("file", workbook))
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/import/snapshots/preview")
                        .file(new MockMultipartFile("file", workbook))
                        .param("snapshotDate", "2026-10-20")
                        .param("reportingPeriod", "1 кв 2026")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void previewAndSessionErrorsReturnContractCodesForMissingFileUnreadableFileAndUnknownSession() throws Exception {
        String suffix = uniqueSuffix();
        String adminToken = registerAndLogin("iterr-adm-" + suffix, true);

        mockMvc.perform(multipart("/api/v1/import/clients/preview").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_REQUIRED"));
        mockMvc.perform(multipart("/api/v1/import/clients/preview")
                        .file(new MockMultipartFile("file", "not an excel file".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_UNREADABLE"));
        mockMvc.perform(get("/api/v1/import/sessions/999999999").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/import/sessions/999999999/rows").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/import/sessions/999999999/apply").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_NOT_FOUND"));
    }

    @Test
    void clientRowEditReclassifiesSkippedAndIssueRowsUpdatesCountersAndAppliesEditedValues() throws Exception {
        String suffix = uniqueSuffix();
        String existingCode = "ITZ" + suffix;
        String newCode = "NBW" + suffix;
        String incompleteCode = "NWS" + suffix;
        String badCode = "bad" + suffix + "x";
        String recoveredCode = "NCW" + suffix;
        String adminToken = registerAndLogin("itrowe-adm-" + suffix, true);
        insertClient(existingCode, "123456789012", "Old Name");
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(existingCode, "New Name", null, "Импорт М."),
                new ClientSheetRow(newCode, "New Org", "0987654321", null),
                new ClientSheetRow(incompleteCode, null, null, null),
                new ClientSheetRow(badCode, null, null, null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(4)))
                .andExpect(jsonPath("$.content[0].action").value("UPDATE"))
                .andExpect(jsonPath("$.content[2].rowNo").value(3))
                .andExpect(jsonPath("$.content[2].action").value("SKIPPED"))
                .andExpect(jsonPath("$.content[3].rowNo").value(4))
                .andExpect(jsonPath("$.content[3].action").value("ISSUE"))
                .andReturn();
        long skippedRowId = readRowId(rows, 2);
        long issueRowId = readRowId(rows, 3);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + incompleteCode + "\",\"organizationName\":\"Fixed Org\","
                                + "\"inn\":\"1234567890\",\"manager\":\"Импорт И.\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) skippedRowId))
                .andExpect(jsonPath("$.rowNo").value(3))
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andExpect(jsonPath("$.kcrCode").value(incompleteCode))
                .andExpect(jsonPath("$.organizationName").value("Fixed Org"))
                .andExpect(jsonPath("$.clientCommand.inn").value("1234567890"))
                .andExpect(jsonPath("$.clientCommand.manager").value("Импорт И."))
                .andExpect(jsonPath("$.message").value(nullValue()))
                .andExpect(jsonPath("$.sheet").value(nullValue()));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + issueRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + recoveredCode.toLowerCase(Locale.ROOT)
                                + "\",\"organizationName\":\"Recovered Org\",\"inn\":\"0987654321\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) issueRowId))
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andExpect(jsonPath("$.kcrCode").value(recoveredCode))
                .andExpect(jsonPath("$.organizationName").value("Recovered Org"))
                .andExpect(jsonPath("$.clientCommand.inn").value("0987654321"))
                .andExpect(jsonPath("$.message").value(nullValue()));
        usedKcrCodes.add(recoveredCode);
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.rowsTotal").value(4))
                .andExpect(jsonPath("$.session.createCount").value(3))
                .andExpect(jsonPath("$.session.updateCount").value(1))
                .andExpect(jsonPath("$.session.unmatchedCount").value(0))
                .andExpect(jsonPath("$.session.issueCount").value(0))
                .andExpect(jsonPath("$.stale").value(false));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/refresh")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.createCount").value(3))
                .andExpect(jsonPath("$.stale").value(false));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[2].action").value("CREATE"))
                .andExpect(jsonPath("$.content[2].organizationName").value("Fixed Org"))
                .andExpect(jsonPath("$.content[3].action").value("CREATE"))
                .andExpect(jsonPath("$.content[3].organizationName").value("Recovered Org"));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        assertTrue(clientExists(recoveredCode));
        assertEquals("Recovered Org", organizationName(recoveredCode));
        assertEquals("Fixed Org", organizationName(incompleteCode));
        assertEquals("1234567890", inn(incompleteCode));
        assertEquals("Импорт И.", manager(incompleteCode));
    }

    @Test
    void clientRowEditRejectsNonProblematicRowsBadValuesDuplicateCodesAndAppliedSessions() throws Exception {
        String suffix = uniqueSuffix();
        String existingCode = "ITZ" + suffix;
        String newCode = "NBW" + suffix;
        String incompleteCode = "NWS" + suffix;
        String adminToken = registerAndLogin("itrowr-adm-" + suffix, true);
        insertClient(existingCode, "123456789012", "Old Name");
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(existingCode, "New Name", null, null),
                new ClientSheetRow(newCode, "New Org", "0987654321", null),
                new ClientSheetRow(incompleteCode, null, null, null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andExpect(jsonPath("$.content[0].action").value("UPDATE"))
                .andExpect(jsonPath("$.content[2].action").value("SKIPPED"))
                .andReturn();
        long updateRowId = readRowId(rows, 0);
        long skippedRowId = readRowId(rows, 2);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + updateRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + newCode + "\",\"organizationName\":\"Other Org\","
                                + "\"inn\":\"0123456789\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_NOT_EDITABLE"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/999999999/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + incompleteCode + "\",\"organizationName\":\"Fixed Org\","
                                + "\"inn\":\"1234567890\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_NOT_FOUND"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + newCode + "\",\"totalDocuments\":5,\"notTransferredDocuments\":2}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_NOT_EDITABLE"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + existingCode + "\",\"organizationName\":\"Duplicate Org\","
                                + "\"inn\":\"1234567890\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_KCR_CODE_DUPLICATE"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"bad\",\"organizationName\":\"Org\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + newCode + "\",\"inn\":\"123\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + newCode + "\",\"kpp\":\"12\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(put("/api/v1/import/sessions/999999999/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + incompleteCode + "\",\"organizationName\":\"Fixed Org\","
                                + "\"inn\":\"1234567890\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + skippedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + incompleteCode + "\",\"organizationName\":\"Late Org\","
                                + "\"inn\":\"1234567890\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_SESSION_ALREADY_APPLIED"));
    }

    @Test
    void snapshotRowEditMatchesClientKeepsSessionDateAndPeriodAndAppliesSnapshot() throws Exception {
        String suffix = uniqueSuffix();
        String matchedCode = "SNP" + suffix;
        String unmatchedCode = "UNK" + suffix;
        String badValueCode = "BVL" + suffix;
        String adminToken = registerAndLogin("itsnpe-adm-" + suffix, true);
        Long clientId = insertClient(matchedCode, "1234567890", "Snapshot Org");
        byte[] workbook = snapshotWorkbookWithRows(
                List.of(new SnapshotSheetRow(unmatchedCode, 10), new SnapshotSheetRow(badValueCode, "много")));
        long sessionId = readSessionId(previewSnapshots(adminToken, workbook, "срезы.xlsx", "2026-10-20", "1 кв 2026"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("UNMATCHED"))
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].message", containsString("is not a whole number")))
                .andReturn();
        long unmatchedRowId = readRowId(rows, 0);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + unmatchedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + matchedCode + "\",\"totalDocuments\":10,"
                                + "\"notTransferredDocuments\":3}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) unmatchedRowId))
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andExpect(jsonPath("$.kcrCode").value(matchedCode))
                .andExpect(jsonPath("$.targetClientId").value(clientId.intValue()))
                .andExpect(jsonPath("$.totalInFile").value(10))
                .andExpect(jsonPath("$.totalResolved").value(10))
                .andExpect(jsonPath("$.notTransferred").value(3))
                .andExpect(jsonPath("$.snapshotCommand.kcrCode").value(matchedCode))
                .andExpect(jsonPath("$.snapshotCommand.reportingPeriod").value("1 кв 2026"))
                .andExpect(jsonPath("$.snapshotCommand.snapshotDate").value("2026-10-20"))
                .andExpect(jsonPath("$.snapshotCommand.totalDocuments").value(10))
                .andExpect(jsonPath("$.snapshotCommand.notTransferredDocuments").value(3));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.createCount").value(1))
                .andExpect(jsonPath("$.session.unmatchedCount").value(0))
                .andExpect(jsonPath("$.session.issueCount").value(1));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        assertEquals(1, snapshotCountForClient(clientId));
        assertEquals(
                10,
                jdbcTemplate.queryForObject(
                        "SELECT total_documents FROM document_transfer_snapshots WHERE client_id = ?",
                        Integer.class,
                        clientId));
        assertEquals(
                3,
                jdbcTemplate.queryForObject(
                        "SELECT not_transferred_documents FROM document_transfer_snapshots WHERE client_id = ?",
                        Integer.class,
                        clientId));
    }

    @Test
    void snapshotRowEditRejectsInvalidCountsAndWrongSessionType() throws Exception {
        String suffix = uniqueSuffix();
        String matchedCode = "SNP" + suffix;
        String firstUnmatchedCode = "UNK" + suffix;
        String secondUnmatchedCode = "UNX" + suffix;
        String adminToken = registerAndLogin("itsnpx-adm-" + suffix, true);
        insertClient(matchedCode, "1234567890", "Snapshot Org");
        byte[] workbook = snapshotWorkbookWithRows(List.of(
                new SnapshotSheetRow(matchedCode, 4),
                new SnapshotSheetRow(firstUnmatchedCode, 6),
                new SnapshotSheetRow(secondUnmatchedCode, 8)));
        long sessionId = readSessionId(previewSnapshots(adminToken, workbook, "срезы.xlsx", "2026-10-20", "1 кв 2026"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andExpect(jsonPath("$.content[0].action").value("CREATE"))
                .andExpect(jsonPath("$.content[1].action").value("UNMATCHED"))
                .andExpect(jsonPath("$.content[2].action").value("UNMATCHED"))
                .andReturn();
        long firstUnmatchedRowId = readRowId(rows, 1);
        long secondUnmatchedRowId = readRowId(rows, 2);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + firstUnmatchedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + matchedCode + "\",\"totalDocuments\":10,"
                                + "\"notTransferredDocuments\":3}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_KCR_CODE_DUPLICATE"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + secondUnmatchedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + secondUnmatchedCode + "\",\"totalDocuments\":3,"
                                + "\"notTransferredDocuments\":5}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_COUNTS_INVALID"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + secondUnmatchedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + secondUnmatchedCode + "\",\"notTransferredDocuments\":-1}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + secondUnmatchedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + secondUnmatchedCode + "\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + secondUnmatchedRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + secondUnmatchedCode + "\",\"totalDocuments\":\"abc\","
                                + "\"notTransferredDocuments\":1}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST_BODY"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + secondUnmatchedRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + secondUnmatchedCode + "\",\"organizationName\":\"Org\","
                                + "\"inn\":\"0123456789\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_NOT_EDITABLE"));
    }

    @Test
    void operatorReceivesForbiddenOnRowEditEndpoints() throws Exception {
        String suffix = uniqueSuffix();
        String newCode = "NBW" + suffix;
        String adminToken = registerAndLogin("itoprw-adm-" + suffix, true);
        String operatorToken = registerAndLogin("itoprw-op-" + suffix, false);
        byte[] workbook = clientWorkbook(List.of(new ClientSheetRow(newCode, "Org", "0987654321", null)));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/1/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + newCode + "\",\"organizationName\":\"Org\","
                                + "\"inn\":\"0987654321\"}")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/1/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + newCode + "\",\"notTransferredDocuments\":1}")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectedRowKeepsItsValuesAndIsFixedFromThePrefilledData() throws Exception {
        String suffix = uniqueSuffix();
        String completeCode = "NBW" + suffix;
        String issueCode = "BIN" + suffix;
        String adminToken = registerAndLogin("itfix-adm-" + suffix, true);
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(completeCode, "Первая Организация", "0987654321", "Менеджер Один"),
                new ClientSheetRow(issueCode, "Вторая Организация", "123", "Менеджер Два")));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));

        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.createCount").value(1))
                .andExpect(jsonPath("$.session.issueCount").value(1))
                .andExpect(jsonPath("$.stale").value(false));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("CREATE"))
                .andExpect(jsonPath("$.content[0].kcrCode").value(completeCode))
                .andExpect(jsonPath("$.content[1].rowNo").value(2))
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].kcrCode").value(issueCode))
                .andExpect(jsonPath("$.content[1].organizationName").value("Вторая Организация"))
                .andExpect(jsonPath("$.content[1].clientCommand.kcrCode").value(issueCode))
                .andExpect(jsonPath("$.content[1].clientCommand.inn").value(nullValue()))
                .andExpect(jsonPath("$.content[1].clientCommand.manager").value("Менеджер Два"))
                .andExpect(jsonPath("$.content[1].message", containsString("INN must")))
                .andExpect(jsonPath("$.content[1].problemFields").value(equalTo(Map.of("inn", "123"))))
                .andReturn();
        long issueRowId = readRowId(rows, 1);

        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/refresh")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.createCount").value(1))
                .andExpect(jsonPath("$.session.issueCount").value(1))
                .andExpect(jsonPath("$.stale").value(false));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].clientCommand.kcrCode").value(issueCode))
                .andExpect(jsonPath("$.content[1].organizationName").value("Вторая Организация"));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + issueRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + issueCode + "\",\"organizationName\":\"Вторая Организация\","
                                + "\"inn\":\"0987654321\",\"manager\":\"Менеджер Два\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) issueRowId))
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andExpect(jsonPath("$.kcrCode").value(issueCode))
                .andExpect(jsonPath("$.clientCommand.inn").value("0987654321"))
                .andExpect(jsonPath("$.problemFields").value(nullValue()));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.createCount").value(2))
                .andExpect(jsonPath("$.session.issueCount").value(0))
                .andExpect(jsonPath("$.stale").value(false));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        assertTrue(clientExists(issueCode));
        assertEquals("Вторая Организация", organizationName(issueCode));
        assertEquals("0987654321", inn(issueCode));
        assertTrue(clientExists(completeCode));
    }

    @Test
    void duplicateRowsKeepFullCommandsAndIssueRowsDoNotBlockEachOther() throws Exception {
        String suffix = uniqueSuffix();
        String duplicateCode = "DUP" + suffix;
        String adminToken = registerAndLogin("itdup-adm-" + suffix, true);
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(duplicateCode, "Дубль Организация", "0987654321", "Менеджер Один"),
                new ClientSheetRow(duplicateCode, "Дубль Организация", "0987654321", "Менеджер Два")));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[0].kcrCode").value(duplicateCode))
                .andExpect(jsonPath("$.content[0].clientCommand.kcrCode").value(duplicateCode))
                .andExpect(jsonPath("$.content[0].clientCommand.manager").value("Менеджер Один"))
                .andExpect(jsonPath("$.content[0].message", containsString("Duplicate KCR code")))
                .andExpect(jsonPath("$.content[0].problemFields").value(equalTo(Map.of("kcrCode", duplicateCode))))
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].clientCommand.kcrCode").value(duplicateCode))
                .andExpect(jsonPath("$.content[1].clientCommand.manager").value("Менеджер Два"))
                .andExpect(jsonPath("$.content[1].message", containsString("Duplicate KCR code")))
                .andExpect(jsonPath("$.content[1].problemFields").value(equalTo(Map.of("kcrCode", duplicateCode))))
                .andReturn();
        long firstRowId = readRowId(rows, 0);
        long secondRowId = readRowId(rows, 1);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + firstRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + duplicateCode + "\",\"organizationName\":\"Дубль Организация\","
                                + "\"inn\":\"0987654321\",\"manager\":\"Менеджер Один\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andExpect(jsonPath("$.kcrCode").value(duplicateCode));
        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + secondRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + duplicateCode + "\",\"organizationName\":\"Дубль Организация\","
                                + "\"inn\":\"0987654321\",\"manager\":\"Менеджер Два\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_KCR_CODE_DUPLICATE"));
    }

    @Test
    void issueRowCannotReuseCodeOfACommandRow() throws Exception {
        String suffix = uniqueSuffix();
        String sharedCode = "SHR" + suffix;
        String adminToken = registerAndLogin("itshr-adm-" + suffix, true);
        byte[] workbook = clientWorkbook(List.of(
                new ClientSheetRow(sharedCode, "Основная Организация", "0987654321", "Менеджер Один"),
                new ClientSheetRow(sharedCode, "Проблемная Организация", "123", "Менеджер Два")));
        long sessionId = readSessionId(previewClients(adminToken, workbook, "клиенты.xlsx"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("CREATE"))
                .andExpect(jsonPath("$.content[0].kcrCode").value(sharedCode))
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].clientCommand.kcrCode").value(sharedCode))
                .andExpect(jsonPath("$.content[1].clientCommand.inn").value(nullValue()))
                .andExpect(jsonPath("$.content[1].message", containsString("INN must")))
                .andExpect(jsonPath("$.content[1].problemFields").value(equalTo(Map.of("inn", "123"))))
                .andReturn();
        long issueRowId = readRowId(rows, 1);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + issueRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + sharedCode
                                + "\",\"organizationName\":\"Проблемная Организация\","
                                + "\"inn\":\"0987654321\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ROW_KCR_CODE_DUPLICATE"));
    }

    @Test
    void snapshotIssueRowKeepsCodeAndTotalWithEmptyNotTransferred() throws Exception {
        String suffix = uniqueSuffix();
        String matchedCode = "SNP" + suffix;
        String issueCode = "ISN" + suffix;
        String adminToken = registerAndLogin("itsnpi-adm-" + suffix, true);
        Long clientId = insertClient(matchedCode, "1234567890", "Snapshot Org");
        byte[] workbook = snapshotWorkbookWithRows(List.of(new SnapshotSheetRow(issueCode, 100, "abc")));
        long sessionId = readSessionId(previewSnapshots(adminToken, workbook, "срезы.xlsx", "2026-10-20", "1 кв 2026"));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[0].kcrCode").value(issueCode))
                .andExpect(jsonPath("$.content[0].snapshotCommand.kcrCode").value(issueCode))
                .andExpect(
                        jsonPath("$.content[0].snapshotCommand.totalDocuments").value(100))
                .andExpect(jsonPath("$.content[0].snapshotCommand.notTransferredDocuments")
                        .value(nullValue()))
                .andExpect(jsonPath("$.content[0].totalInFile").value(100))
                .andExpect(jsonPath("$.content[0].notTransferred").value(nullValue()))
                .andExpect(jsonPath("$.content[0].message", containsString("is not a whole number")))
                .andExpect(jsonPath("$.content[0].problemFields")
                        .value(equalTo(Map.of("notTransferredDocuments", "abc"))));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stale").value(false));
        mockMvc.perform(post("/api/v1/import/sessions/" + sessionId + "/apply")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));
        assertEquals(0, snapshotCountForClient(clientId));
        assertFalse(clientExists(issueCode));
    }

    @Test
    void clientRowEditDropsSiblingIssuesOfTheSameFileRow() throws Exception {
        String suffix = uniqueSuffix();
        String issueCode = "BKR" + suffix;
        String adminToken = registerAndLogin("itsib-adm-" + suffix, true);
        byte[] content;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(3).setCellValue("ИНН");
            header.createCell(4).setCellValue("КПП");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue(issueCode);
            data.createCell(3).setCellValue("123");
            data.createCell(4).setCellValue("7705");
            workbook.write(out);
            content = out.toByteArray();
        }
        usedKcrCodes.add(issueCode);
        long sessionId = readSessionId(previewClients(adminToken, content, "клиенты.xlsx"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[0].sheet").value("Все КЦР"))
                .andExpect(jsonPath("$.content[0].excelRow").value(3))
                .andExpect(jsonPath("$.content[0].problemFields").value(equalTo(Map.of("inn", "123", "kpp", "7705"))))
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].sheet").value("Все КЦР"))
                .andExpect(jsonPath("$.content[1].excelRow").value(3))
                .andExpect(jsonPath("$.content[1].problemFields").value(equalTo(Map.of("inn", "123", "kpp", "7705"))))
                .andReturn();
        long firstRowId = readRowId(rows, 0);
        MvcResult sessionBefore = mockMvc.perform(
                        get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.rowsTotal").value(2))
                .andExpect(jsonPath("$.session.issueCount").value(2))
                .andReturn();
        int rowsTotalBefore = objectMapper
                .readTree(sessionBefore.getResponse().getContentAsString())
                .path("session")
                .path("rowsTotal")
                .asInt();
        int issueCountBefore = objectMapper
                .readTree(sessionBefore.getResponse().getContentAsString())
                .path("session")
                .path("issueCount")
                .asInt();

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + firstRowId + "/client")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + issueCode + "\",\"organizationName\":\"Исправленная Организация\","
                                + "\"inn\":\"0987654321\",\"kpp\":\"770501001\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) firstRowId))
                .andExpect(jsonPath("$.action").value("CREATE"))
                .andExpect(jsonPath("$.problemFields").value(nullValue()));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value((int) firstRowId))
                .andExpect(jsonPath("$.content[0].action").value("CREATE"));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.rowsTotal").value(rowsTotalBefore - 1))
                .andExpect(jsonPath("$.session.issueCount").value(issueCountBefore - 2))
                .andExpect(jsonPath("$.session.createCount").value(1));
    }

    @Test
    void snapshotRowEditDropsSiblingIssuesOfTheSameFileRow() throws Exception {
        String suffix = uniqueSuffix();
        String matchedCode = "SNP" + suffix;
        String badCode = "BG" + suffix;
        String adminToken = registerAndLogin("itsnd-adm-" + suffix, true);
        insertClient(matchedCode, "1234567890", "Snapshot Org");
        byte[] content = snapshotWorkbookWithRows(List.of(new SnapshotSheetRow(badCode, 100, "abc")));
        long sessionId = readSessionId(previewSnapshots(adminToken, content, "срезы.xlsx", "2026-10-20", "1 кв 2026"));
        MvcResult rows = mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[0].excelRow").value(3))
                .andExpect(jsonPath("$.content[1].action").value("ISSUE"))
                .andExpect(jsonPath("$.content[1].excelRow").value(3))
                .andReturn();
        long firstRowId = readRowId(rows, 0);

        mockMvc.perform(put("/api/v1/import/sessions/" + sessionId + "/rows/" + firstRowId + "/snapshot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + matchedCode + "\",\"totalDocuments\":100,"
                                + "\"notTransferredDocuments\":3}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) firstRowId))
                .andExpect(jsonPath("$.action").value("CREATE"));
        mockMvc.perform(get("/api/v1/import/sessions/" + sessionId + "/rows")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value((int) firstRowId))
                .andExpect(jsonPath("$.content[0].action").value("CREATE"));
    }

    private byte[] clientWorkbook(List<ClientSheetRow> rows) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Название");
            header.createCell(3).setCellValue("ИНН");
            header.createCell(9).setCellValue("ФИО менеджера");
            int rowIndex = 2;
            for (ClientSheetRow sheetRow : rows) {
                Row row = sheet.createRow(rowIndex++);
                row.createCell(1).setCellValue(sheetRow.kcrCode());
                if (sheetRow.organizationName() != null) {
                    row.createCell(2).setCellValue(sheetRow.organizationName());
                }
                if (sheetRow.inn() != null) {
                    row.createCell(3).setCellValue(sheetRow.inn());
                }
                if (sheetRow.manager() != null) {
                    row.createCell(9).setCellValue(sheetRow.manager());
                }
                usedKcrCodes.add(sheetRow.kcrCode());
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private byte[] snapshotWorkbook(String matchedCode, String unmatchedCode, String... periods) throws Exception {
        usedKcrCodes.add(matchedCode);
        usedKcrCodes.add(unmatchedCode);
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String period : periods) {
                Sheet sheet = workbook.createSheet(period);
                Row header = sheet.createRow(1);
                header.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
                header.createCell(4).setCellValue("Всего не отправлено документов");

                Row matched = sheet.createRow(2);
                matched.createCell(0).setCellValue(matchedCode);
                matched.createCell(4).setCellValue(4);

                Row unmatched = sheet.createRow(3);
                unmatched.createCell(0).setCellValue(unmatchedCode);
                unmatched.createCell(4).setCellValue(10);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private byte[] snapshotWorkbookWithRows(List<SnapshotSheetRow> rows) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Лист1");
            Row header = sheet.createRow(1);
            header.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
            header.createCell(3).setCellValue("документов всего");
            header.createCell(4).setCellValue("Всего не отправлено документов");
            int rowIndex = 2;
            for (SnapshotSheetRow sheetRow : rows) {
                Row row = sheet.createRow(rowIndex++);
                row.createCell(0).setCellValue(sheetRow.kcrCode());
                if (sheetRow.total() instanceof Integer total) {
                    row.createCell(3).setCellValue(total);
                }
                if (sheetRow.notTransferred() instanceof Integer count) {
                    row.createCell(4).setCellValue(count);
                } else {
                    row.createCell(4).setCellValue(String.valueOf(sheetRow.notTransferred()));
                }
                usedKcrCodes.add(sheetRow.kcrCode());
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private MvcResult previewClients(String token, byte[] workbook, String fileName) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/v1/import/clients/preview")
                        .file(new MockMultipartFile(
                                "file", fileName, MediaType.APPLICATION_OCTET_STREAM_VALUE, workbook))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.status").value("PREVIEWED"))
                .andReturn();
        trackedSessionIds.add(readSessionId(result));
        return result;
    }

    private MvcResult previewSnapshots(
            String token, byte[] workbook, String fileName, String snapshotDate, String reportingPeriod)
            throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/v1/import/snapshots/preview")
                        .file(new MockMultipartFile(
                                "file", fileName, MediaType.APPLICATION_OCTET_STREAM_VALUE, workbook))
                        .param("snapshotDate", snapshotDate)
                        .param("reportingPeriod", reportingPeriod)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.status").value("PREVIEWED"))
                .andReturn();
        trackedSessionIds.add(readSessionId(result));
        return result;
    }

    private long readSessionId(MvcResult result) {
        try {
            return objectMapper
                    .readTree(result.getResponse().getContentAsString())
                    .path("session")
                    .path("id")
                    .asLong();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("Failed to read session id from response", e);
        }
    }

    private long readRowId(MvcResult result, int index) {
        try {
            return objectMapper
                    .readTree(result.getResponse().getContentAsString())
                    .path("content")
                    .path(index)
                    .path("id")
                    .asLong();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("Failed to read row id from response", e);
        }
    }

    private Long insertClient(String kcrCode, String inn, String organizationName) {
        usedKcrCodes.add(kcrCode);
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name) VALUES (?, ?, ?)",
                kcrCode,
                inn,
                organizationName);
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
    }

    private void insertSnapshot(
            Long clientId,
            String reportingPeriod,
            LocalDate snapshotDate,
            Integer totalDocuments,
            int notTransferredDocuments) {
        jdbcTemplate.update(
                "INSERT INTO document_transfer_snapshots "
                        + "(client_id, reporting_period, snapshot_date, total_documents, not_transferred_documents) "
                        + "VALUES (?, ?, ?, ?, ?)",
                clientId,
                reportingPeriod,
                snapshotDate,
                totalDocuments,
                notTransferredDocuments);
    }

    private String registerAndLogin(String username, boolean promoteToAdmin) throws Exception {
        createdUsernames.add(username);
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, ?)",
                username,
                passwordEncoder.encode("password123"),
                username,
                promoteToAdmin ? "ADMIN" : "OPERATOR");
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return extractAccessToken(login.getResponse().getContentAsString());
    }

    private long snapshotCountForClient(Long clientId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_transfer_snapshots WHERE client_id = ?", Integer.class, clientId);
        return count == null ? 0 : count;
    }

    private List<String> importEventComments(Long clientId) {
        return jdbcTemplate.queryForList(
                "SELECT comment FROM client_events WHERE client_id = ? AND type = 'IMPORT'", String.class, clientId);
    }

    private String organizationName(String kcrCode) {
        return jdbcTemplate.queryForObject(
                "SELECT organization_name FROM clients WHERE kcr_code = ?", String.class, kcrCode);
    }

    private String inn(String kcrCode) {
        return jdbcTemplate.queryForObject("SELECT inn FROM clients WHERE kcr_code = ?", String.class, kcrCode);
    }

    private String manager(String kcrCode) {
        return jdbcTemplate.queryForObject("SELECT manager FROM clients WHERE kcr_code = ?", String.class, kcrCode);
    }

    private Long clientIdByCode(String kcrCode) {
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
    }

    private boolean clientExists(String kcrCode) {
        Integer count =
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM clients WHERE kcr_code = ?", Integer.class, kcrCode);
        return count != null && count > 0;
    }

    private String uniqueSuffix() {
        return String.format("%03d%02d", System.currentTimeMillis() % 1000, suffixCounter++ % 100);
    }

    private List<Long> selectIds(String sqlWithPlaceholders, Collection<String> values) {
        if (values.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.queryForList(
                sqlWithPlaceholders.formatted(inPlaceholders(values.size())), Long.class, values.toArray());
    }

    private void deleteWhereIn(String sqlWithPlaceholders, Collection<Long> values) {
        if (!values.isEmpty()) {
            jdbcTemplate.update(sqlWithPlaceholders.formatted(inPlaceholders(values.size())), values.toArray());
        }
    }

    private String inPlaceholders(int count) {
        List<String> placeholders = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            placeholders.add("?");
        }
        return String.join(", ", placeholders);
    }

    private String extractAccessToken(String json) {
        Matcher matcher = TOKEN_PATTERN.matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    private record ClientSheetRow(String kcrCode, String organizationName, String inn, String manager) {}

    private record SnapshotSheetRow(String kcrCode, Object total, Object notTransferred) {

        SnapshotSheetRow(String kcrCode, Object notTransferred) {
            this(kcrCode, null, notTransferred);
        }
    }
}
