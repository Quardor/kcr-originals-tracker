package ru.quard0r.kcrbackend.clients;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
class WorklistFilterIntegrationTest {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Europe/Moscow");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<Long> createdClientIds = new ArrayList<>();

    private String adminToken;
    private Long adminId;

    @BeforeEach
    void seedAdmin() throws Exception {
        String username = "wladm-" + UUID.randomUUID().toString().substring(0, 8);
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, 'ADMIN')",
                username,
                passwordEncoder.encode("password123"),
                username);
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = TOKEN_PATTERN.matcher(login.getResponse().getContentAsString());
        assertTrue(matcher.find());
        adminToken = matcher.group(1);
        adminId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    @AfterEach
    void deleteClientsCreatedDuringTest() {
        for (Long clientId : createdClientIds) {
            jdbcTemplate.update("DELETE FROM document_transfer_snapshots WHERE client_id = ?", clientId);
            jdbcTemplate.update("DELETE FROM client_events WHERE client_id = ?", clientId);
            jdbcTemplate.update("DELETE FROM clients WHERE id = ?", clientId);
        }
    }

    @Test
    void previewAppliesClientTypeInclusionAndExclusion() throws Exception {
        String vip = uniqueCode();
        String techPartner = uniqueCode();
        String noType = uniqueCode();
        insertClient(vip, "VIP", "NOT_IN_WORK", null, null);
        insertClient(techPartner, "TECH_PARTNER", "NOT_IN_WORK", null, null);
        insertClient(noType, null, "NOT_IN_WORK", null, null);

        String included = preview("{\"clientTypes\":[\"VIP\"]}");
        assertTrue(included.contains(vip));
        assertFalse(included.contains(techPartner));
        assertFalse(included.contains(noType));

        String includedBoth = preview("{\"clientTypes\":[\"VIP\",\"TECH_PARTNER\"]}");
        assertTrue(includedBoth.contains(vip));
        assertTrue(includedBoth.contains(techPartner));
        assertFalse(includedBoth.contains(noType));

        String excluded = preview("{\"excludeClientTypes\":[\"VIP\"]}");
        assertFalse(excluded.contains(vip));
        assertTrue(excluded.contains(techPartner));
        assertTrue(excluded.contains(noType));
    }

    @Test
    void previewAppliesNewcomerTypeIncludingAutoNewcomers() throws Exception {
        String storedNewcomer = uniqueCode();
        String autoByWorkStartDate = uniqueCode();
        String autoByCreatedAt = uniqueCode();
        String oldNoTypes = uniqueCode();
        insertClientCreatedAt(
                storedNewcomer, java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(365))));
        jdbcTemplate.update(
                "INSERT INTO client_client_types (client_id, client_type) VALUES (?, ?)",
                jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, storedNewcomer),
                "NEWCOMER");
        insertClientCreatedAt(
                autoByWorkStartDate,
                java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(365))));
        setWorkStartDate(
                jdbcTemplate.queryForObject(
                        "SELECT id FROM clients WHERE kcr_code = ?", Long.class, autoByWorkStartDate),
                LocalDate.now().minusMonths(5));
        insertClientCreatedAt(autoByCreatedAt, java.sql.Timestamp.from(java.time.Instant.now()));
        insertClientCreatedAt(
                oldNoTypes, java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(365))));

        String included = preview("{\"clientTypes\":[\"NEWCOMER\"]}");
        assertTrue(included.contains(storedNewcomer));
        assertTrue(included.contains(autoByWorkStartDate));
        assertTrue(included.contains(autoByCreatedAt));
        assertFalse(included.contains(oldNoTypes));

        String excluded = preview("{\"excludeClientTypes\":[\"NEWCOMER\"]}");
        assertFalse(excluded.contains(storedNewcomer));
        assertFalse(excluded.contains(autoByWorkStartDate));
        assertFalse(excluded.contains(autoByCreatedAt));
        assertTrue(excluded.contains(oldNoTypes));
    }

    @Test
    void previewAppliesInWorkFilter() throws Exception {
        String occupiedPool = uniqueCode();
        String workingStage = uniqueCode();
        String freePool = uniqueCode();
        String idle = uniqueCode();
        insertClient(occupiedPool, "VIP", "IN_POOL", adminId, null);
        insertClient(workingStage, "VIP", "FIRST_CALL", null, null);
        insertClient(freePool, "VIP", "IN_POOL", null, null);
        insertClient(idle, "VIP", "NOT_IN_WORK", null, null);

        String inWork = preview("{\"inWork\":true}");
        assertTrue(inWork.contains(occupiedPool));
        assertTrue(inWork.contains(workingStage));
        assertFalse(inWork.contains(freePool));
        assertFalse(inWork.contains(idle));

        String notInWork = preview("{\"inWork\":false}");
        assertTrue(notInWork.contains(freePool));
        assertTrue(notInWork.contains(idle));
        assertFalse(notInWork.contains(occupiedPool));
        assertFalse(notInWork.contains(workingStage));
    }

    @Test
    void previewAppliesAssignedFilter() throws Exception {
        String assignedClient = uniqueCode();
        String unassignedClient = uniqueCode();
        insertClient(assignedClient, "VIP", "NOT_IN_WORK", adminId, null);
        insertClient(unassignedClient, "VIP", "NOT_IN_WORK", null, null);

        String assigned = preview("{\"assigned\":true}");
        assertTrue(assigned.contains(assignedClient));
        assertFalse(assigned.contains(unassignedClient));

        String unassigned = preview("{\"assigned\":false}");
        assertTrue(unassigned.contains(unassignedClient));
        assertFalse(unassigned.contains(assignedClient));
    }

    @Test
    void previewAppliesNextContactOverdueFilter() throws Exception {
        LocalDate businessToday = LocalDate.now(BUSINESS_ZONE);
        String overdue = uniqueCode();
        String dueToday = uniqueCode();
        String future = uniqueCode();
        String noDate = uniqueCode();
        insertClient(overdue, "VIP", "NOT_IN_WORK", null, businessToday.minusDays(1));
        insertClient(dueToday, "VIP", "NOT_IN_WORK", null, businessToday);
        insertClient(future, "VIP", "NOT_IN_WORK", null, businessToday.plusDays(1));
        insertClient(noDate, "VIP", "NOT_IN_WORK", null, null);

        String overdueOnly = preview("{\"nextContactOverdue\":true}");
        assertTrue(overdueOnly.contains(overdue));
        assertTrue(overdueOnly.contains(dueToday));
        assertFalse(overdueOnly.contains(future));
        assertFalse(overdueOnly.contains(noDate));

        String notOverdue = preview("{\"nextContactOverdue\":false}");
        assertTrue(notOverdue.contains(future));
        assertTrue(notOverdue.contains(noDate));
        assertFalse(notOverdue.contains(overdue));
        assertFalse(notOverdue.contains(dueToday));
    }

    @Test
    void previewAppliesHadUntransferredDocumentsFilter() throws Exception {
        String everInDebt = uniqueCode();
        String neverInDebt = uniqueCode();
        String openDebt = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(everInDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(neverInDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(openDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(everInDebt, LocalDate.of(2030, 1, 5), 10, 5);
        insertSnapshot(everInDebt, LocalDate.of(2030, 2, 5), 10, 0);
        insertSnapshot(neverInDebt, LocalDate.of(2030, 2, 5), 10, 0);
        insertSnapshot(openDebt, LocalDate.of(2030, 2, 5), 10, 4);

        String withFlag = preview("{\"hadUntransferredDocuments\":true}");
        assertTrue(withFlag.contains(everInDebt));
        assertFalse(withFlag.contains(neverInDebt));
        assertTrue(withFlag.contains(openDebt));
        assertFalse(withFlag.contains(noSnapshots));

        String withoutFlag = preview("{\"hadUntransferredDocuments\":false}");
        assertTrue(withoutFlag.contains(neverInDebt));
        assertTrue(withoutFlag.contains(noSnapshots));
        assertFalse(withoutFlag.contains(everInDebt));
        assertFalse(withoutFlag.contains(openDebt));

        String noFlag = preview("{}");
        assertTrue(noFlag.contains(everInDebt));
        assertTrue(noFlag.contains(neverInDebt));
        assertTrue(noFlag.contains(openDebt));
        assertTrue(noFlag.contains(noSnapshots));
    }

    @Test
    void previewAppliesHasDebtFilter() throws Exception {
        String debt = uniqueCode();
        String zeroDebt = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(debt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(zeroDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(debt, LocalDate.of(2030, 2, 5), 10, 5);
        insertSnapshot(zeroDebt, LocalDate.of(2030, 2, 5), 10, 0);

        String withDebt = preview("{\"hasDebt\":true}");
        assertTrue(withDebt.contains(debt));
        assertFalse(withDebt.contains(zeroDebt));
        assertFalse(withDebt.contains(noSnapshots));

        String hasDebtFalseIsNoCondition = preview("{\"hasDebt\":false}");
        assertTrue(hasDebtFalseIsNoCondition.contains(debt));
        assertTrue(hasDebtFalseIsNoCondition.contains(zeroDebt));
        assertTrue(hasDebtFalseIsNoCondition.contains(noSnapshots));
    }

    @Test
    void previewAppliesMinDebtFilterIncludingBoundaryEquality() throws Exception {
        String threeDebt = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(threeDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(threeDebt, LocalDate.of(2030, 2, 5), 10, 3);

        String atMin = preview("{\"minDebt\":3}");
        assertTrue(atMin.contains(threeDebt));
        assertFalse(atMin.contains(noSnapshots));

        String aboveMin = preview("{\"minDebt\":4}");
        assertFalse(aboveMin.contains(threeDebt));
        assertFalse(aboveMin.contains(noSnapshots));

        String zeroMin = preview("{\"minDebt\":0}");
        assertTrue(zeroMin.contains(threeDebt));
        assertTrue(zeroMin.contains(noSnapshots));

        String oneMin = preview("{\"minDebt\":1}");
        assertTrue(oneMin.contains(threeDebt));
        assertFalse(oneMin.contains(noSnapshots));
    }

    @Test
    void previewAppliesMinUntransferredPercentFilter() throws Exception {
        String halfDebt = uniqueCode();
        String zeroTotal = uniqueCode();
        String zeroTotalNewcomerRisk = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(halfDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(zeroTotal, "VIP", "NOT_IN_WORK", null, null);
        insertClient(zeroTotalNewcomerRisk, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(halfDebt, LocalDate.of(2030, 2, 5), 10, 5);
        insertSnapshot(zeroTotal, LocalDate.of(2030, 2, 5), 0, 0);
        insertSnapshot(zeroTotalNewcomerRisk, LocalDate.of(2030, 2, 5), 0, 0, "NEWCOMER_RISK");

        String atHalf = preview("{\"minUntransferredPercent\":50.0}");
        assertTrue(atHalf.contains(halfDebt));
        assertFalse(atHalf.contains(zeroTotal));
        assertTrue(atHalf.contains(zeroTotalNewcomerRisk));
        assertFalse(atHalf.contains(noSnapshots));

        String aboveHalf = preview("{\"minUntransferredPercent\":50.01}");
        assertFalse(aboveHalf.contains(halfDebt));
        assertFalse(aboveHalf.contains(zeroTotal));

        String zeroPercent = preview("{\"minUntransferredPercent\":0.0}");
        assertTrue(zeroPercent.contains(halfDebt));
        assertFalse(zeroPercent.contains(zeroTotal));
        assertTrue(zeroPercent.contains(zeroTotalNewcomerRisk));
        assertTrue(zeroPercent.contains(noSnapshots));
    }

    @Test
    void previewAppliesMaxUntransferredPercentFilter() throws Exception {
        String halfDebt = uniqueCode();
        String zeroTotal = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(halfDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(zeroTotal, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(halfDebt, LocalDate.of(2030, 2, 5), 10, 5);
        insertSnapshot(zeroTotal, LocalDate.of(2030, 2, 5), 0, 0);

        String atHalf = preview("{\"maxUntransferredPercent\":50.0}");
        assertTrue(atHalf.contains(halfDebt));
        assertTrue(atHalf.contains(zeroTotal));
        assertTrue(atHalf.contains(noSnapshots));

        String belowHalf = preview("{\"maxUntransferredPercent\":49.99}");
        assertFalse(belowHalf.contains(halfDebt));
        assertTrue(belowHalf.contains(zeroTotal));
        assertTrue(belowHalf.contains(noSnapshots));
    }

    @Test
    void previewAppliesLowDynamicsFilter() throws Exception {
        String unchangedGrowing = uniqueCode();
        String persistent = uniqueCode();
        String decreasing = uniqueCode();
        String nullCategory = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(unchangedGrowing, "VIP", "NOT_IN_WORK", null, null);
        insertClient(persistent, "VIP", "NOT_IN_WORK", null, null);
        insertClient(decreasing, "VIP", "NOT_IN_WORK", null, null);
        insertClient(nullCategory, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(unchangedGrowing, LocalDate.of(2030, 2, 5), 10, 5, "UNCHANGED_OR_GROWING");
        insertSnapshot(persistent, LocalDate.of(2030, 2, 5), 10, 5, "PERSISTENT");
        insertSnapshot(decreasing, LocalDate.of(2030, 2, 5), 10, 5, "DECREASING");
        insertSnapshot(nullCategory, LocalDate.of(2030, 2, 5), 10, 5);

        String lowDynamics = preview("{\"lowDynamics\":true}");
        assertTrue(lowDynamics.contains(unchangedGrowing));
        assertTrue(lowDynamics.contains(persistent));
        assertFalse(lowDynamics.contains(decreasing));
        assertFalse(lowDynamics.contains(nullCategory));
        assertFalse(lowDynamics.contains(noSnapshots));

        String withoutLowDynamics = preview("{}");
        assertTrue(withoutLowDynamics.contains(decreasing));
        assertTrue(withoutLowDynamics.contains(nullCategory));
        assertTrue(withoutLowDynamics.contains(noSnapshots));
    }

    @Test
    void previewAppliesDynamicsCategoryFilter() throws Exception {
        String decreasing = uniqueCode();
        String noDebt = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(decreasing, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(decreasing, LocalDate.of(2030, 2, 5), 10, 5, "DECREASING");
        insertSnapshot(noDebt, LocalDate.of(2030, 2, 5), 10, 0, "NO_DEBT");

        String decreasingOnly = preview("{\"dynamicsCategory\":\"DECREASING\"}");
        assertTrue(decreasingOnly.contains(decreasing));
        assertFalse(decreasingOnly.contains(noDebt));
        assertFalse(decreasingOnly.contains(noSnapshots));

        String noDebtOnly = preview("{\"dynamicsCategory\":\"NO_DEBT\"}");
        assertFalse(noDebtOnly.contains(decreasing));
        assertTrue(noDebtOnly.contains(noDebt));
        assertTrue(noDebtOnly.contains(noSnapshots));
    }

    @Test
    void previewAppliesDynamicsCategoriesFilter() throws Exception {
        String decreasing = uniqueCode();
        String nullCategory = uniqueCode();
        String noSnapshots = uniqueCode();
        insertClient(decreasing, "VIP", "NOT_IN_WORK", null, null);
        insertClient(nullCategory, "VIP", "NOT_IN_WORK", null, null);
        insertClient(noSnapshots, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(decreasing, LocalDate.of(2030, 2, 5), 10, 5, "DECREASING");
        insertSnapshot(nullCategory, LocalDate.of(2030, 2, 5), 10, 5);

        String withoutNoDebt = preview("{\"dynamicsCategories\":[\"DECREASING\",\"PERSISTENT\"]}");
        assertTrue(withoutNoDebt.contains(decreasing));
        assertFalse(withoutNoDebt.contains(nullCategory));
        assertFalse(withoutNoDebt.contains(noSnapshots));

        String withNoDebt = preview("{\"dynamicsCategories\":[\"DECREASING\",\"NO_DEBT\"]}");
        assertTrue(withNoDebt.contains(decreasing));
        assertTrue(withNoDebt.contains(noSnapshots));

        String emptyListAppliesNoCondition = preview("{\"dynamicsCategories\":[]}");
        assertTrue(emptyListAppliesNoCondition.contains(decreasing));
        assertTrue(emptyListAppliesNoCondition.contains(nullCategory));
        assertTrue(emptyListAppliesNoCondition.contains(noSnapshots));
    }

    @Test
    void previewAppliesDynamicsCategoryTogetherWithCategories() throws Exception {
        String decreasing = uniqueCode();
        insertClient(decreasing, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(decreasing, LocalDate.of(2030, 2, 5), 10, 5, "DECREASING");

        String matchingBoth =
                preview("{\"dynamicsCategory\":\"DECREASING\",\"dynamicsCategories\":[\"DECREASING\",\"PERSISTENT\"]}");
        assertTrue(matchingBoth.contains(decreasing));

        String conflictingBoth =
                preview("{\"dynamicsCategory\":\"PERSISTENT\",\"dynamicsCategories\":[\"DECREASING\",\"PERSISTENT\"]}");
        assertFalse(conflictingBoth.contains(decreasing));
    }

    @Test
    void previewAppliesDebtFiltersTogetherWithSearch() throws Exception {
        String matchingDebt = uniqueCode();
        String zeroDebt = uniqueCode();
        insertClient(matchingDebt, "VIP", "NOT_IN_WORK", null, null);
        insertClient(zeroDebt, "VIP", "NOT_IN_WORK", null, null);
        insertSnapshot(matchingDebt, LocalDate.of(2030, 2, 5), 10, 5);
        insertSnapshot(zeroDebt, LocalDate.of(2030, 2, 5), 10, 0);

        String matchingSearchAndDebt = preview("{\"search\":\"" + matchingDebt.substring(0, 8)
                + "\",\"hasDebt\":true,\"minDebt\":4,\"minUntransferredPercent\":40.0}");
        assertTrue(matchingSearchAndDebt.contains(matchingDebt));

        String zeroDebtExcludedByDebtFilters =
                preview("{\"search\":\"" + zeroDebt.substring(0, 8) + "\",\"hasDebt\":true}");
        assertFalse(zeroDebtExcludedByDebtFilters.contains(zeroDebt));
    }

    private String uniqueCode() {
        return "WLF"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 9).toUpperCase(Locale.ROOT);
    }

    private void insertClient(
            String kcrCode, String clientType, String stage, Long assigneeId, LocalDate nextContactAt) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage, assignee_id, "
                        + "next_contact_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                kcrCode,
                "123456789012",
                "Worklist Filter Organization",
                stage,
                assigneeId,
                nextContactAt,
                java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(365))));
        if (clientType != null) {
            jdbcTemplate.update(
                    "INSERT INTO client_client_types (client_id, client_type) VALUES (?, ?)",
                    jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode),
                    clientType);
        }
        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        createdClientIds.add(clientId);
    }

    private void insertClientCreatedAt(String kcrCode, java.sql.Timestamp createdAt) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage, created_at) "
                        + "VALUES (?, ?, ?, 'NOT_IN_WORK', ?)",
                kcrCode,
                "123456789012",
                "Worklist Filter Organization",
                createdAt);
        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        createdClientIds.add(clientId);
    }

    private void setWorkStartDate(Long clientId, LocalDate workStartDate) {
        jdbcTemplate.update("UPDATE clients SET work_start_date = ? WHERE id = ?", workStartDate, clientId);
    }

    private void insertSnapshot(
            String kcrCode, LocalDate snapshotDate, Integer totalDocuments, Integer notTransferredDocuments) {
        insertSnapshot(kcrCode, snapshotDate, totalDocuments, notTransferredDocuments, null);
    }

    private void insertSnapshot(
            String kcrCode,
            LocalDate snapshotDate,
            Integer totalDocuments,
            Integer notTransferredDocuments,
            String dynamicsCategory) {
        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        jdbcTemplate.update(
                "INSERT INTO document_transfer_snapshots (client_id, reporting_period, snapshot_date, "
                        + "total_documents, not_transferred_documents, dynamics_category) "
                        + "VALUES (?, '2030-Q1', ?, ?, ?, ?)",
                clientId,
                snapshotDate,
                totalDocuments,
                notTransferredDocuments,
                dynamicsCategory);
    }

    private String preview(String body) throws Exception {
        return mockMvc.perform(post("/api/v1/worklist/preview")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }
}
