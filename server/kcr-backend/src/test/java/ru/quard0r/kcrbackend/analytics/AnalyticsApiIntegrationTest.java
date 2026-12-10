package ru.quard0r.kcrbackend.analytics;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class AnalyticsApiIntegrationTest {
    private static final String XLSX_MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Pattern ACCESS_TOKEN_PATTERN = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern TEST_USER_PATTERN = Pattern.compile("^anl-(op|adm)-[0-9a-f]{8}$");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void wipeDirectoryData() {
        wipeDirectory();
    }

    @AfterEach
    void wipeDirectoryAndTestUsers() {
        wipeDirectory();
        jdbcTemplate.update(
                "DELETE FROM refresh_tokens WHERE user_id IN " + "(SELECT id FROM users WHERE username ~ ?)",
                TEST_USER_PATTERN.pattern());
        jdbcTemplate.update("DELETE FROM users WHERE username ~ ?", TEST_USER_PATTERN.pattern());
    }

    @Test
    void summaryReturnsTotalsAndUpperCaseCategoryKeys() throws Exception {
        String opSuffix = uniqueSuffix();
        Long operatorId = insertUser("anl-op-" + opSuffix, false);
        Long debtorId = insertClient(code(opSuffix + "a"), "FIRST_CALL", operatorId);
        Long cleanId = insertClient(code(opSuffix + "b"), "IN_POOL", null);
        insertSnapshot(debtorId, "2026-11", LocalDate.of(2026, 11, 5), 8, 2, "DECREASING");
        insertSnapshot(debtorId, "2026-12", LocalDate.of(2026, 12, 5), 8, 2, "PERSISTENT");
        insertSnapshot(cleanId, "2026-12", LocalDate.of(2026, 12, 6), 4, 0, "NO_DEBT");
        String token = login("anl-op-" + opSuffix);

        mockMvc.perform(get("/api/v1/analytics/summary").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.clients").value(2))
                .andExpect(jsonPath("$.totals.withDebt").value(1))
                .andExpect(jsonPath("$.totals.notTransferredDocuments").value(2))
                .andExpect(jsonPath("$.byDynamicsCategory.PERSISTENT").value(1))
                .andExpect(jsonPath("$.byDynamicsCategory.NO_DEBT").value(1))
                .andExpect(jsonPath("$.byDynamicsCategory.FIRST_OCCURRENCE").value(0))
                .andExpect(jsonPath("$.byDynamicsCategory.NEWCOMER_RISK").value(0))
                .andExpect(jsonPath("$.byStage.FIRST_CALL").value(1))
                .andExpect(jsonPath("$.byStage.IN_POOL").value(1))
                .andExpect(jsonPath("$.byStage.CLAIM_WORK").value(0));
    }

    @Test
    void dynamicsSeriesUsesEnumNamesAndOrdersPeriods() throws Exception {
        String suffix = uniqueSuffix();
        Long clientId = insertClient(code(suffix + "a"), "IN_POOL", null);
        insertSnapshot(clientId, "2026-12", LocalDate.of(2026, 12, 1), 5, 3, "DECREASING");
        insertSnapshot(clientId, "2026-12", LocalDate.of(2026, 12, 5), 5, 0, "NO_DEBT");
        insertSnapshot(clientId, "2026-11", LocalDate.of(2026, 11, 5), 5, 1, null);
        insertSnapshot(clientId, "2026-10", LocalDate.of(2026, 10, 5), 5, 1, "FIRST_OCCURRENCE");
        insertUser("anl-adm-" + suffix, true);
        String token = login("anl-adm-" + suffix);

        MvcResult result = mockMvc.perform(get("/api/v1/analytics/dynamics").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        List<Map<String, Object>> series = JsonPath.read(result.getResponse().getContentAsString(), "$.series");
        assertEquals(2, series.size());
        assertEquals("2026-10", series.get(0).get("period"));
        assertEquals("2026-12", series.get(1).get("period"));
        assertEquals(1, ((Number) series.get(1).get("NO_DEBT")).intValue());
        assertEquals(0, ((Number) series.get(1).get("DECREASING")).intValue());
        assertEquals(1, ((Number) series.get(0).get("FIRST_OCCURRENCE")).intValue());
    }

    @Test
    void topDebtReturnsSortedItemsWithComputedPercentAndRejectsBadLimit() throws Exception {
        String suffix = uniqueSuffix();
        Long operatorId = insertUser("anl-op-" + suffix, false);
        String debtorCode = code(suffix + "a");
        Long debtorId = insertClient(debtorCode, "RECHECK", operatorId);
        insertSnapshot(debtorId, "2026-12", LocalDate.of(2026, 12, 5), 8, 2, "PERSISTENT");
        Long worstId = insertClient(code(suffix + "b"), "RECHECK", null);
        insertSnapshot(worstId, "2026-12", LocalDate.of(2026, 12, 5), 10, 9, "PERSISTENT");
        Long noTotalId = insertClient(code(suffix + "c"), "RECHECK", null);
        insertSnapshot(noTotalId, "2026-12", LocalDate.of(2026, 12, 5), null, 5, "PERSISTENT");
        Long cleanId = insertClient(code(suffix + "d"), "RECHECK", null);
        insertSnapshot(cleanId, "2026-12", LocalDate.of(2026, 12, 5), 5, 0, "NO_DEBT");
        insertUser("anl-adm-" + suffix, true);
        String token = login("anl-adm-" + suffix);

        MvcResult result = mockMvc.perform(get("/api/v1/analytics/top-debt").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        List<Map<String, Object>> items = JsonPath.read(result.getResponse().getContentAsString(), "$.items");
        assertEquals(2, items.size());
        assertEquals(code(suffix + "b"), items.get(0).get("kcrCode"));
        assertEquals(90.0, ((Number) items.get(0).get("percentNotTransferred")).doubleValue());
        assertEquals(debtorCode, items.get(1).get("kcrCode"));
        assertEquals(25.0, ((Number) items.get(1).get("percentNotTransferred")).doubleValue());
        assertEquals("anl-op-" + suffix, items.get(1).get("assigneeDisplayName"));
        assertEquals("2026-12-05", items.get(1).get("snapshotDate"));
        assertEquals(8, ((Number) items.get(1).get("totalDocuments")).intValue());

        mockMvc.perform(get("/api/v1/analytics/top-debt?limit=0").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("INVALID_REQUEST_PARAMETER")));
    }

    @Test
    void operatorsReturnsLoadAndUnassignedTotals() throws Exception {
        String suffix = uniqueSuffix();
        Long operatorId = insertUser("anl-op-" + suffix, false);
        insertClient(code(suffix + "a"), "FIRST_CALL", operatorId, LocalDate.of(2026, 1, 1));
        insertClient(code(suffix + "b"), "FIRST_CALL", operatorId, LocalDate.of(2999, 1, 1));
        insertClient(code(suffix + "c"), "IN_POOL", null, LocalDate.of(2026, 1, 1));
        insertClient(code(suffix + "d"), "COMPLETED", null, LocalDate.of(2026, 1, 1));
        insertUser("anl-adm-" + suffix, true);
        String token = login("anl-adm-" + suffix);

        mockMvc.perform(get("/api/v1/analytics/operators").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operators.length()").value(1))
                .andExpect(jsonPath("$.operators[0].operatorId").value(operatorId.intValue()))
                .andExpect(jsonPath("$.operators[0].displayName").value("anl-op-" + suffix))
                .andExpect(jsonPath("$.operators[0].inWork").value(2))
                .andExpect(jsonPath("$.operators[0].dueToday").value(1))
                .andExpect(jsonPath("$.totals.assigned").value(2))
                .andExpect(jsonPath("$.totals.dueToday").value(3))
                .andExpect(jsonPath("$.totals.unassignedInPool").value(1))
                .andExpect(jsonPath("$.totals.dueTodayUnassigned").value(2));
    }

    @Test
    void adminExportOfSummaryReturnsXlsxWorkbook() throws Exception {
        String suffix = uniqueSuffix();
        Long clientId = insertClient(code(suffix + "a"), "IN_POOL", null);
        insertSnapshot(clientId, "2026-12", LocalDate.of(2026, 12, 5), 4, 1, "PERSISTENT");
        insertUser("anl-adm-" + suffix, true);
        String adminToken = login("anl-adm-" + suffix);

        MvcResult result = mockMvc.perform(post("/api/v1/analytics/export/xlsx")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"analytics_summary\"}"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(XLSX_MEDIA_TYPE))
                .andExpect(header().string("Content-Disposition", containsString("analytics_summary_")))
                .andExpect(header().string("Content-Disposition", containsString(".xlsx")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        byte[] body = result.getResponse().getContentAsByteArray();
        assertEquals('P', body[0]);
        assertEquals('K', body[1]);
    }

    @Test
    void operatorExportIsForbidden() throws Exception {
        String suffix = uniqueSuffix();
        insertUser("anl-op-" + suffix, false);
        String operatorToken = login("anl-op-" + suffix);

        mockMvc.perform(post("/api/v1/analytics/export/xlsx")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"analytics_summary\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void exportWithUnknownKindIsRejected() throws Exception {
        String suffix = uniqueSuffix();
        insertUser("anl-adm-" + suffix, true);
        String adminToken = login("anl-adm-" + suffix);

        mockMvc.perform(post("/api/v1/analytics/export/xlsx")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"analytics_unknown\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("INVALID_REQUEST_PARAMETER")));
    }

    private void wipeDirectory() {
        jdbcTemplate.update("DELETE FROM document_transfer_snapshots");
        jdbcTemplate.update("DELETE FROM client_events");
        jdbcTemplate.update("DELETE FROM sanctions");
        jdbcTemplate.update("DELETE FROM claims");
        jdbcTemplate.update("DELETE FROM email_drafts");
        jdbcTemplate.update("DELETE FROM call_list_items");
        jdbcTemplate.update("DELETE FROM clients");
    }

    private Long insertUser(String username, boolean promoteToAdmin) {
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, ?)",
                username,
                passwordEncoder.encode("password123"),
                username,
                promoteToAdmin ? "ADMIN" : "OPERATOR");
        return userId(username);
    }

    private Long insertClient(String kcrCode, String stage, Long assigneeId) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage, assignee_id) "
                        + "VALUES (?, ?, ?, ?, ?)",
                kcrCode,
                "123456789012",
                "Analytics " + kcrCode,
                stage,
                assigneeId);
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
    }

    private Long insertClient(String kcrCode, String stage, Long assigneeId, LocalDate nextContactAt) {
        Long clientId = insertClient(kcrCode, stage, assigneeId);
        jdbcTemplate.update("UPDATE clients SET next_contact_at = ? WHERE id = ?", nextContactAt, clientId);
        return clientId;
    }

    private void insertSnapshot(
            Long clientId,
            String reportingPeriod,
            LocalDate snapshotDate,
            Integer totalDocuments,
            Integer notTransferredDocuments,
            String dynamicsCategory) {
        jdbcTemplate.update(
                "INSERT INTO document_transfer_snapshots "
                        + "(client_id, reporting_period, snapshot_date, total_documents, not_transferred_documents, "
                        + "dynamics_category) VALUES (?, ?, ?, ?, ?, ?)",
                clientId,
                reportingPeriod,
                snapshotDate,
                totalDocuments,
                notTransferredDocuments,
                dynamicsCategory);
    }

    private String login(String username) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = ACCESS_TOKEN_PATTERN.matcher(login.getResponse().getContentAsString());
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    private String code(String seed) {
        return "ANL" + String.format("%05d", Math.floorMod(seed.hashCode(), 100000));
    }

    private String uniqueSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
