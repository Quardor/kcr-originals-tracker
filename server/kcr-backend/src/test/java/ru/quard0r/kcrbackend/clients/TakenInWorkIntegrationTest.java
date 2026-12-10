package ru.quard0r.kcrbackend.clients;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import org.springframework.test.web.servlet.ResultMatcher;

@SpringBootTest
@AutoConfigureMockMvc
class TakenInWorkIntegrationTest {

    private static final Pattern FIELD_PATTERN =
            Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"|\"refreshToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @AfterEach
    void deleteTakenInWorkClients() {
        jdbcTemplate.update("DELETE FROM document_transfer_snapshots WHERE client_id IN ("
                + "SELECT id FROM clients WHERE kcr_code LIKE 'TIW%')");
        jdbcTemplate.update(
                "DELETE FROM claims WHERE client_id IN (" + "SELECT id FROM clients WHERE kcr_code LIKE 'TIW%')");
        jdbcTemplate.update("DELETE FROM client_events WHERE client_id IN ("
                + "SELECT id FROM clients WHERE kcr_code LIKE 'TIW%')");
        jdbcTemplate.update("DELETE FROM clients WHERE kcr_code LIKE 'TIW%'");
    }

    @Test
    void takenInWorkMatchesOnlyTakeEventsAndReportsCurrentState() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = tiwCode(suffix);
        Long clientId = insertClient(kcrCode);
        String operatorToken = registerAndLogin("tiw-a-" + suffix, false);
        String adminToken = registerAndLogin("tiw-adm-" + suffix, true);
        Long adminId = userId("tiw-adm-" + suffix);

        mockMvc.perform(post("/api/v1/clients/" + clientId + "/take")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/clients/" + clientId + "/assignment")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + adminId + "}"))
                .andExpect(status().isOk());

        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-03-10 07:00:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                clientId);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-03-10 12:00:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Ответственный: %'",
                clientId);

        String response = performTakenInWork("2030-03-10", "2030-03-10", adminToken, status().isOk());

        assertEquals(
                1,
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(DISTINCT ce.client_id) FROM client_events ce "
                                + "JOIN clients c ON c.id = ce.client_id WHERE c.kcr_code LIKE 'TIW%' "
                                + "AND ce.created_at >= '2030-03-10 00:00:00+03' "
                                + "AND ce.created_at < '2030-03-11 00:00:00+03' "
                                + "AND ce.type = 'ASSIGNEE_CHANGED' AND ce.comment LIKE 'Взят в работу: %'",
                        Integer.class));

        Map<String, Object> item = itemByKcrCode(response, kcrCode);
        assertNotNull(item);
        assertEquals("tiw-a-" + suffix, item.get("takenBy"));
        assertEquals("2030-03-10T04:00:00Z", item.get("takenAt"));
        assertEquals("tiw-adm-" + suffix, item.get("assigneeName"));
        assertEquals("FIRST_CALL", item.get("stage"));
        assertTrue(inWorkOf(item));
        assertEquals(clientId, clientIdOf(item));
    }

    @Test
    void takenInWorkListsClientReleasedAfterTakeWithCurrentState() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = tiwCode(suffix);
        Long clientId = insertClient(kcrCode);
        String operatorToken = registerAndLogin("tiw-b-" + suffix, false);
        String adminToken = registerAndLogin("tiw-adm-" + suffix, true);
        Long operatorId = userId("tiw-b-" + suffix);

        mockMvc.perform(post("/api/v1/clients/" + clientId + "/take")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + operatorId + "}"))
                .andExpect(status().isOk());

        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-04-01 09:00:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                clientId);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-04-02 09:00:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Ответственный: %'",
                clientId);

        String response = performTakenInWork("2030-04-01", "2030-04-02", adminToken, status().isOk());

        Map<String, Object> item = itemByKcrCode(response, kcrCode);
        assertNotNull(item);
        assertEquals("tiw-b-" + suffix, item.get("takenBy"));
        assertEquals("2030-04-01T06:00:00Z", item.get("takenAt"));
        assertNull(item.get("assigneeName"));
        assertEquals("FIRST_CALL", item.get("stage"));
        assertTrue(inWorkOf(item));
    }

    @Test
    void takenInWorkAppliesInclusiveDateWindowBoundaries() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String firstCode = tiwCode(suffix + "a");
        String secondCode = tiwCode(suffix + "b");
        Long firstId = insertClient(firstCode);
        Long secondId = insertClient(secondCode);
        String adminToken = registerAndLogin("tiw-adm-" + suffix, true);

        take(firstId, adminToken);
        resetToPool(firstId);
        take(secondId, adminToken);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-01-10 23:30:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                firstId);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-01-11 00:30:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                secondId);

        String firstDayOnly = performTakenInWork("2030-01-10", "2030-01-10", adminToken, status().isOk());
        assertNotNull(itemByKcrCode(firstDayOnly, firstCode));
        assertNull(itemByKcrCode(firstDayOnly, secondCode));

        String secondDayOnly = performTakenInWork("2030-01-11", "2030-01-11", adminToken, status().isOk());
        assertNull(itemByKcrCode(secondDayOnly, firstCode));
        assertNotNull(itemByKcrCode(secondDayOnly, secondCode));

        String bothDays = performTakenInWork("2030-01-10", "2030-01-11", adminToken, status().isOk());
        Map<String, Object> firstItem = itemByKcrCode(bothDays, firstCode);
        Map<String, Object> secondItem = itemByKcrCode(bothDays, secondCode);
        assertNotNull(firstItem);
        assertNotNull(secondItem);
        assertTrue(bothDays.indexOf(secondCode) < bothDays.indexOf(firstCode));
    }

    @Test
    void takenInWorkLimitsItemsButKeepsTotal() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Long firstId = insertClient(tiwCode(suffix + "a"));
        Long secondId = insertClient(tiwCode(suffix + "b"));
        Long thirdId = insertClient(tiwCode(suffix + "c"));
        String adminToken = registerAndLogin("tiw-adm-" + suffix, true);

        take(firstId, adminToken);
        resetToPool(firstId);
        take(secondId, adminToken);
        resetToPool(secondId);
        take(thirdId, adminToken);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-02-01 10:00:00+03' "
                        + "WHERE client_id IN (?, ?, ?) AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                firstId, secondId, thirdId);

        mockMvc.perform(get("/api/v1/clients/taken-in-work")
                        .param("from", "2030-02-01")
                        .param("to", "2030-02-01")
                        .param("limit", "2")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void takenInWorkWorksWithoutParamsAndWithOneSidedBounds() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String earlierCode = tiwCode(suffix + "a");
        String laterCode = tiwCode(suffix + "b");
        Long earlierId = insertClient(earlierCode);
        Long laterId = insertClient(laterCode);
        String adminToken = registerAndLogin("tiw-adm-" + suffix, true);

        take(earlierId, adminToken);
        take(laterId, adminToken);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-06-01 10:00:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                earlierId);
        jdbcTemplate.update(
                "UPDATE client_events SET created_at = '2030-06-03 10:00:00+03' "
                        + "WHERE client_id = ? AND type = 'ASSIGNEE_CHANGED' "
                        + "AND comment LIKE 'Взят в работу: %'",
                laterId);

        String unbounded = mockMvc.perform(
                        get("/api/v1/clients/taken-in-work").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(greaterThanOrEqualTo(1)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNotNull(itemByKcrCode(unbounded, earlierCode));
        assertNotNull(itemByKcrCode(unbounded, laterCode));

        String fromOnly = mockMvc.perform(get("/api/v1/clients/taken-in-work")
                        .param("from", "2030-06-02")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNull(itemByKcrCode(fromOnly, earlierCode));
        assertNotNull(itemByKcrCode(fromOnly, laterCode));

        String toOnly = mockMvc.perform(get("/api/v1/clients/taken-in-work")
                        .param("to", "2030-06-02")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertNotNull(itemByKcrCode(toOnly, earlierCode));
        assertNull(itemByKcrCode(toOnly, laterCode));
    }

    @Test
    void takenInWorkRejectsLimitAboveMaximum() throws Exception {
        String adminToken =
                registerAndLogin("tiw-adm-" + UUID.randomUUID().toString().substring(0, 8), true);
        mockMvc.perform(get("/api/v1/clients/taken-in-work")
                        .param("limit", "501")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));
    }

    private String tiwCode(String seed) {
        return "TIW" + String.format("%05d", Math.floorMod(seed.hashCode(), 100000));
    }

    private String performTakenInWork(String from, String to, String token, ResultMatcher expectedStatus)
            throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/clients/taken-in-work")
                        .param("from", from)
                        .param("to", to)
                        .header("Authorization", "Bearer " + token))
                .andExpect(expectedStatus)
                .andReturn();
        return result.getResponse().getContentAsString();
    }

    private void take(Long clientId, String token) throws Exception {
        mockMvc.perform(post("/api/v1/clients/" + clientId + "/take").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private void resetToPool(Long clientId) {
        jdbcTemplate.update("UPDATE clients SET stage = 'IN_POOL', assignee_id = NULL WHERE id = ?", clientId);
    }

    private Map<String, Object> itemByKcrCode(String json, String kcrCode) {
        List<Map<String, Object>> matches = JsonPath.read(json, "$.items[?(@.kcrCode == '" + kcrCode + "')]");
        return matches.isEmpty() ? null : matches.get(0);
    }

    private long clientIdOf(Map<String, Object> item) {
        return ((Number) item.get("clientId")).longValue();
    }

    private boolean inWorkOf(Map<String, Object> item) {
        return Boolean.TRUE.equals(item.get("inWork"));
    }

    private Long insertClient(String kcrCode) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage) VALUES (?, ?, ?, 'IN_POOL')",
                kcrCode,
                "123456789012",
                "Taken In Work Organization");
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    private String registerAndLogin(String username, boolean promoteToAdmin) throws Exception {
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
}
