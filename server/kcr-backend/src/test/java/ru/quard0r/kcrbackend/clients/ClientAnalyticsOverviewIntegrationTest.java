package ru.quard0r.kcrbackend.clients;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ClientAnalyticsOverviewIntegrationTest {

    private static final Pattern FIELD_PATTERN =
            Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"|\"refreshToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @AfterEach
    void deleteOverviewClients() {
        jdbcTemplate.update("DELETE FROM document_transfer_snapshots WHERE client_id IN ("
                + "SELECT id FROM clients WHERE kcr_code LIKE 'CAOV%')");
        jdbcTemplate.update("DELETE FROM client_events WHERE client_id IN ("
                + "SELECT id FROM clients WHERE kcr_code LIKE 'CAOV%')");
        jdbcTemplate.update("DELETE FROM clients WHERE kcr_code LIKE 'CAOV%'");
    }

    @Test
    void operatorOverviewContainsAllClients() throws Exception {
        String suffix = uniqueSuffix();
        String firstCode = overviewCode(suffix + "a");
        String secondCode = overviewCode(suffix + "b");
        String thirdCode = overviewCode(suffix + "c");
        Long firstId = insertClient(firstCode);
        Long secondId = insertClient(secondCode);
        insertClient(thirdCode);
        String operatorToken = registerAndLogin("caov-op-" + suffix, false);
        Long operatorId = userId("caov-op-" + suffix);
        String adminToken = registerAndLogin("caov-adm-" + suffix, true);
        Long adminId = userId("caov-adm-" + suffix);
        assignClient(firstId, operatorId);
        assignClient(secondId, adminId);

        Map<String, Object> overview = performOverview(operatorToken);

        List<Map<String, Object>> clients = readClients(overview);
        List<String> ownCodes = List.of(firstCode, secondCode, thirdCode);
        assertEquals(3, clients.stream().filter(item -> ownCodes.contains(kcrCodeOf(item))).count());
        assertTrue(containsKcrCode(clients, firstCode));
        assertTrue(containsKcrCode(clients, secondCode));
        assertTrue(containsKcrCode(clients, thirdCode));
        assertEquals(operatorId, assigneeIdOf(itemByKcrCode(clients, firstCode)));
        assertEquals(adminId, assigneeIdOf(itemByKcrCode(clients, secondCode)));
        assertEquals("caov-adm-" + suffix, itemByKcrCode(clients, secondCode).get("assigneeDisplayName"));
    }

    @Test
    void adminOverviewContainsAllClients() throws Exception {
        String suffix = uniqueSuffix();
        String firstCode = overviewCode(suffix + "a");
        String secondCode = overviewCode(suffix + "b");
        String thirdCode = overviewCode(suffix + "c");
        Long firstId = insertClient(firstCode);
        insertClient(secondCode);
        insertClient(thirdCode);
        String operatorToken = registerAndLogin("caov-op-" + suffix, false);
        Long operatorId = userId("caov-op-" + suffix);
        assignClient(firstId, operatorId);
        String adminToken = registerAndLogin("caov-adm-" + suffix, true);

        Map<String, Object> overview = performOverview(adminToken);

        List<Map<String, Object>> clients = readClients(overview);
        List<String> ownCodes = List.of(firstCode, secondCode, thirdCode);
        assertEquals(3, clients.stream().filter(item -> ownCodes.contains(kcrCodeOf(item))).count());
        assertTrue(containsKcrCode(clients, firstCode));
        assertTrue(containsKcrCode(clients, secondCode));
        assertTrue(containsKcrCode(clients, thirdCode));
        assertEquals(operatorId, assigneeIdOf(itemByKcrCode(clients, firstCode)));
    }

    @Test
    void overviewSnapshotsCoverEveryClientWithCorrectClientId() throws Exception {
        String suffix = uniqueSuffix();
        String firstCode = overviewCode(suffix + "a");
        String secondCode = overviewCode(suffix + "b");
        String thirdCode = overviewCode(suffix + "c");
        Long firstId = insertClient(firstCode);
        Long secondId = insertClient(secondCode);
        Long thirdId = insertClient(thirdCode);
        insertSnapshot(firstId, "2026-11", LocalDate.of(2026, 11, 1), 4, 1);
        insertSnapshot(firstId, "2026-12", LocalDate.of(2026, 12, 1), 5, 5);
        insertSnapshot(secondId, "2026-11", LocalDate.of(2026, 11, 5), 2, 0);
        insertSnapshot(thirdId, "2026-11", LocalDate.of(2026, 11, 9), 3, 2);
        insertSnapshot(thirdId, "2026-12", LocalDate.of(2026, 12, 9), 3, 1);
        String adminToken = registerAndLogin("caov-adm-" + suffix, true);

        Map<String, Object> overview = performOverview(adminToken);

        Map<Long, List<Map<String, Object>>> snapshotsByClient = new HashMap<>();
        for (Map<String, Object> snapshot : readSnapshots(overview)) {
            snapshotsByClient.computeIfAbsent(clientIdOf(snapshot), key -> new ArrayList<>()).add(snapshot);
        }
        assertEquals(Set.of(firstId, secondId, thirdId), snapshotsByClient.keySet());
        assertEquals(2, snapshotsByClient.get(firstId).size());
        assertEquals(1, snapshotsByClient.get(secondId).size());
        assertEquals(2, snapshotsByClient.get(thirdId).size());
        Map<String, Object> firstSnapshot = snapshotsByClient.get(firstId).get(0);
        assertEquals("2026-11", firstSnapshot.get("reportingPeriod"));
        assertEquals(LocalDate.of(2026, 11, 1).toString(), firstSnapshot.get("snapshotDate"));
        assertEquals(25.0, ((Number) firstSnapshot.get("percentNotTransferred")).doubleValue());
    }

    @Test
    void overviewReturnsEmptyArraysForEmptyDirectory() throws Exception {
        String adminToken = registerAndLogin("caov-adm-" + uniqueSuffix(), true);
        wipeDirectory();
        String operatorToken = registerAndLogin("caov-op-" + uniqueSuffix(), false);

        Map<String, Object> adminOverview = performOverview(adminToken);
        Map<String, Object> operatorOverview = performOverview(operatorToken);

        assertTrue(readClients(adminOverview).isEmpty());
        assertTrue(readSnapshots(adminOverview).isEmpty());
        assertTrue(readClients(operatorOverview).isEmpty());
        assertTrue(readSnapshots(operatorOverview).isEmpty());
    }

    private Map<String, Object> performOverview(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/clients/overview")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readClients(Map<String, Object> overview) {
        return (List<Map<String, Object>>) overview.get("clients");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readSnapshots(Map<String, Object> overview) {
        return (List<Map<String, Object>>) overview.get("snapshots");
    }

    private Map<String, Object> itemByKcrCode(List<Map<String, Object>> clients, String kcrCode) {
        return clients.stream()
                .filter(item -> kcrCode.equals(item.get("kcrCode")))
                .findFirst()
                .orElseThrow();
    }

    private boolean containsKcrCode(List<Map<String, Object>> clients, String kcrCode) {
        return clients.stream().anyMatch(item -> kcrCode.equals(item.get("kcrCode")));
    }

    private String kcrCodeOf(Map<String, Object> item) {
        return (String) item.get("kcrCode");
    }

    private Long assigneeIdOf(Map<String, Object> item) {
        Object assigneeId = item.get("assigneeId");
        return assigneeId == null ? null : ((Number) assigneeId).longValue();
    }

    private Long clientIdOf(Map<String, Object> snapshot) {
        return ((Number) snapshot.get("clientId")).longValue();
    }

    private String overviewCode(String seed) {
        return "CAOV" + String.format("%05d", Math.floorMod(seed.hashCode(), 100000));
    }

    private Long insertClient(String kcrCode) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage) VALUES (?, ?, ?, 'IN_POOL')",
                kcrCode, "123456789012", "Client Analytics Overview Organization");
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
    }

    private void assignClient(Long clientId, Long userId) {
        jdbcTemplate.update("UPDATE clients SET assignee_id = ? WHERE id = ?", userId, clientId);
    }

    private void insertSnapshot(Long clientId, String reportingPeriod, LocalDate snapshotDate,
                                Integer totalDocuments, int notTransferredDocuments) {
        jdbcTemplate.update(
                "INSERT INTO document_transfer_snapshots "
                        + "(client_id, reporting_period, snapshot_date, total_documents, not_transferred_documents) "
                        + "VALUES (?, ?, ?, ?, ?)",
                clientId, reportingPeriod, snapshotDate, totalDocuments, notTransferredDocuments);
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

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    private String registerAndLogin(String username, boolean promoteToAdmin) throws Exception {
        jdbcTemplate.update("INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, ?)",
                username, passwordEncoder.encode("password123"), username,
                promoteToAdmin ? "ADMIN" : "OPERATOR");
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return extractField(login.getResponse().getContentAsString(), "accessToken");
    }

    private String extractField(String json, String field) {
        Matcher matcher = FIELD_PATTERN.matcher(json);
        while (matcher.find()) {
            if (json.startsWith("\"" + field + "\"", matcher.start())) {
                return matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            }
        }
        return "";
    }

    private String uniqueSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
