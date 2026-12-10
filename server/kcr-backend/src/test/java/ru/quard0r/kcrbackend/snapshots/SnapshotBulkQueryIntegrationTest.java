package ru.quard0r.kcrbackend.snapshots;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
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
class SnapshotBulkQueryIntegrationTest {

    private static final Pattern FIELD_PATTERN =
            Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"|\"refreshToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void bulkSnapshotsGroupedByClientWithinPeriod() throws Exception {
        String digits = String.format("%05d", System.currentTimeMillis() % 100000);
        Long clientA = insertClient("BQA" + digits, "1111111111", "Bulk Org A");
        Long clientB = insertClient("BQB" + digits, "2222222222", "Bulk Org B");
        Long clientC = insertClient("BQC" + digits, "3333333333", "Bulk Org C");
        insertSnapshot(clientA, "4 кв 2025", LocalDate.of(2025, 12, 31), 100, 40);
        insertSnapshot(clientA, "1 кв 2026", LocalDate.of(2026, 1, 15), 100, 25);
        insertSnapshot(clientA, "1 кв 2026", LocalDate.of(2026, 3, 20), 90, 9);
        insertSnapshot(clientA, "2 кв 2026", LocalDate.of(2026, 6, 10), 80, 8);
        insertSnapshot(clientB, "1 кв 2026", LocalDate.of(2026, 2, 5), 50, 5);
        insertSnapshot(clientB, "2 кв 2026", LocalDate.of(2026, 5, 5), 40, 7);
        insertSnapshot(clientB, "2 кв 2026", LocalDate.of(2026, 5, 5), 40, 3);
        String operatorToken = registerAndLogin("itblk-op-" + digits, false);

        mockMvc.perform(get("/api/v1/snapshots")
                        .param("clientIds", clientA + "," + clientB + "," + clientC)
                        .param("from", "2026-01-01")
                        .param("to", "2026-12-31")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].clientId").value(clientA.intValue()))
                .andExpect(jsonPath("$[0].snapshots.length()").value(3))
                .andExpect(jsonPath("$[0].snapshots[0].snapshotDate").value("2026-01-15"))
                .andExpect(jsonPath("$[0].snapshots[0].clientId").value(clientA.intValue()))
                .andExpect(jsonPath("$[0].snapshots[0].reportingPeriod").value("1 кв 2026"))
                .andExpect(jsonPath("$[0].snapshots[0].totalDocuments").value(100))
                .andExpect(jsonPath("$[0].snapshots[0].notTransferredDocuments").value(25))
                .andExpect(jsonPath("$[0].snapshots[0].percentNotTransferred").value(25.0))
                .andExpect(jsonPath("$[0].snapshots[1].snapshotDate").value("2026-03-20"))
                .andExpect(jsonPath("$[0].snapshots[2].snapshotDate").value("2026-06-10"))
                .andExpect(jsonPath("$[1].clientId").value(clientB.intValue()))
                .andExpect(jsonPath("$[1].snapshots.length()").value(3))
                .andExpect(jsonPath("$[1].snapshots[0].snapshotDate").value("2026-02-05"))
                .andExpect(jsonPath("$[1].snapshots[1].snapshotDate").value("2026-05-05"))
                .andExpect(jsonPath("$[1].snapshots[1].notTransferredDocuments").value(7))
                .andExpect(jsonPath("$[1].snapshots[2].notTransferredDocuments").value(3));

        mockMvc.perform(get("/api/v1/snapshots")
                        .param("clientIds", clientA + "," + clientB + "," + clientC)
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].snapshots.length()").value(4))
                .andExpect(jsonPath("$[0].snapshots[0].snapshotDate").value("2025-12-31"))
                .andExpect(jsonPath("$[1].snapshots.length()").value(3));

        mockMvc.perform(get("/api/v1/snapshots")
                        .param("clientIds", clientA + "," + clientB)
                        .param("from", "2026-06-01")
                        .param("to", "2026-01-01")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));

        mockMvc.perform(get("/api/v1/snapshots")
                        .param("clientIds", "")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));
    }

    @Test
    void bulkSnapshotsWithMoreThanFiveHundredClientIdsIsRejected() throws Exception {
        String digits = String.format("%05d", System.currentTimeMillis() % 100000);
        String operatorToken = registerAndLogin("itblk-many-" + digits, false);
        String clientIds =
                LongStream.rangeClosed(1, 501).mapToObj(Long::toString).collect(Collectors.joining(","));

        mockMvc.perform(get("/api/v1/snapshots")
                        .param("clientIds", clientIds)
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));
    }

    @Test
    void bulkSnapshotsWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/snapshots").param("clientIds", "1")).andExpect(status().isUnauthorized());
    }

    private Long insertClient(String kcrCode, String inn, String organizationName) {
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

    private String extractAccessToken(String json) {
        Matcher matcher = FIELD_PATTERN.matcher(json);
        while (matcher.find()) {
            if (json.startsWith("\"accessToken\"", matcher.start())) {
                return matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            }
        }
        return "";
    }
}
