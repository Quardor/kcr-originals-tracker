package ru.quard0r.kcrbackend.clients;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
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

@SpringBootTest
@AutoConfigureMockMvc
class ClientApiIntegrationTest {

    private static final Pattern FIELD_PATTERN =
            Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"|\"refreshToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<Long> createdClientIds = new ArrayList<>();

    @AfterEach
    void deleteClientsCreatedDuringTest() {
        for (Long clientId : createdClientIds) {
            jdbcTemplate.update("DELETE FROM document_transfer_snapshots WHERE client_id = ?", clientId);
            jdbcTemplate.update("DELETE FROM client_events WHERE client_id = ?", clientId);
            jdbcTemplate.update("DELETE FROM clients WHERE id = ?", clientId);
        }
    }

    private String iteCode(String uuidSuffix) {
        return "ITE" + String.format("%05d", Math.floorMod(uuidSuffix.hashCode(), 100000));
    }

    @Test
    void clientApiFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = "kcr_it_" + suffix;
        Long clientId = insertClient(kcrCode, "IT Organization", "VIP", new String[] {"VIP"});

        String operatorToken = registerAndLogin("itop-" + suffix, false);
        String adminToken = registerAndLogin("itadm-" + suffix, true);

        mockMvc.perform(get("/api/v1/clients"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(containsString("\"code\":\"AUTHENTICATION_REQUIRED\"")))
                .andExpect(content().string(matchesPattern(".*\"timestamp\":\"\\d{4}-\\d{2}-\\d{2}T[^\"]+\".*")));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kcrCode)));

        mockMvc.perform(get("/api/v1/clients").param("search", "%").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(kcrCode))));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", "%999%")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(kcrCode))));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("clientTypes", "VIP")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kcrCode)));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("clientTypes", "NEWCOMER")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(kcrCode))));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("clientTypes", "VIP,NEWCOMER")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kcrCode)));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("flag", "VIP")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kcrCode)));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("flag", "INTEGRATOR")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(kcrCode))));

        mockMvc.perform(get("/api/v1/clients")
                        .param("clientTypes", "BOGUS")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/clients")
                        .param("sortBy", "password")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/clients").param("page", "-1").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_FAILED\"")));

        mockMvc.perform(get("/api/v1/clients").param("size", "101").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_FAILED\"")));

        mockMvc.perform(get("/api/v1/clients").param("size", "100").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/clients/" + clientId).header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kcrCode)))
                .andExpect(content().string(containsString("IT Organization")));

        mockMvc.perform(get("/api/v1/clients/999999999").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isNotFound());

        insertSnapshot(clientId, "2025 год", LocalDate.of(2026, 1, 15), 8, 2);
        insertSnapshot(clientId, "1 квартал 2026", LocalDate.of(2026, 4, 10), 10, 3);
        insertSnapshot(clientId, "1 квартал 2026", LocalDate.of(2026, 4, 20), null, 1);

        MvcResult snapshots = mockMvc.perform(get("/api/v1/clients/" + clientId + "/snapshots")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"percentNotTransferred\":25.0")))
                .andExpect(content().string(containsString("\"percentNotTransferred\":30.0")))
                .andExpect(content().string(containsString("\"percentNotTransferred\":null")))
                .andReturn();
        String snapshotsBody = snapshots.getResponse().getContentAsString();
        assertTrue(snapshotsBody.indexOf("2026-01-15") < snapshotsBody.indexOf("2026-04-10"));
        assertTrue(snapshotsBody.indexOf("2026-04-10") < snapshotsBody.indexOf("2026-04-20"));

        mockMvc.perform(get("/api/v1/clients/" + clientId + "/snapshots")
                        .param("reportingPeriod", "2025 год")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2026-01-15")))
                .andExpect(content().string(not(containsString("2026-04-10"))));

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationName\":\"Should not apply\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationName\":\"Updated Organization\",\"manager\":\"Ivanov\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Updated Organization")));

        assertEquals("Updated Organization", organizationName(clientId));
        assertEquals("Ivanov", manager(clientId));
        assertEquals(kcrCode, kcrCode(clientId));

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inn\":\"123\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inn\":\"1234567890\"}"))
                .andExpect(status().isOk());

        assertEquals("1234567890", inn(clientId));
    }

    @Test
    void createClientFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = iteCode(suffix);
        String operatorToken = registerAndLogin("itnew-op-" + suffix, false);
        String adminToken = registerAndLogin("itnew-adm-" + suffix, true);
        String body = "{\"kcrCode\":\"" + kcrCode + "\",\"inn\":\"123456789012\","
                + "\"organizationName\":\"Created Organization\",\"clientTypes\":[\"VIP\"]}";

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString(kcrCode)))
                .andExpect(content().string(containsString("Created Organization")));
        rememberCreatedClient(kcrCode);

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", kcrCode.substring(3))
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kcrCode)));

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"ITE99999\",\"inn\":\"123456789012\"," + "\"organizationName\":\"\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"ITE99998\",\"inn\":\"123\","
                                + "\"organizationName\":\"Organization\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\" ite99997 \",\"inn\":\"123456789012\","
                                + "\"organizationName\":\"Normalized Code Organization\"}"))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("ITE99997")));
        rememberCreatedClient("ITE99997");

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"ITE9999\",\"inn\":\"123456789012\","
                                + "\"organizationName\":\"Organization\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"ITE99996\",\"inn\":\"1234567890\","
                                + "\"organizationName\":\"Ten Digit Inn Organization\"}"))
                .andExpect(status().isCreated());
        rememberCreatedClient("ITE99996");
    }

    @Test
    void contactEmailIsNormalizedOnCreateAndUpdate() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = iteCode(suffix);
        String adminToken = registerAndLogin("itemail-adm-" + suffix, true);

        mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kcrCode\":\"" + kcrCode + "\",\"inn\":\"123456789012\","
                                + "\"organizationName\":\"Organization\",\"contactEmail\":\" contact@mail.com \"}"))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("contact@mail.com")));
        rememberCreatedClient(kcrCode);

        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        assertEquals("contact@mail.com", contactEmail(clientId));

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactEmail\":\"   \"}"))
                .andExpect(status().isOk());
        assertEquals("contact@mail.com", contactEmail(clientId));
    }

    @Test
    void workStartDateChangeRequiresAdmin() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Long clientId = insertClient(iteCode(suffix), "Work Start Organization", null, null);
        setWorkStartDate(clientId, LocalDate.now().minusMonths(1));

        String operatorToken = registerAndLogin("itdate-op-" + suffix, false);
        String adminToken = registerAndLogin("itdate-adm-" + suffix, true);

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workStartDate\":\"" + LocalDate.now() + "\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/clients/" + clientId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workStartDate\":\"" + LocalDate.now() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"workStartDate\":\"" + LocalDate.now() + "\"")))
                .andExpect(content().string(containsString("\"isNewcomer\":true")));

        assertEquals(LocalDate.now(), workStartDate(clientId));
    }

    @Test
    void clientTypesFilterMatchesStoredTypesAndAutoNewcomers() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String operatorToken = registerAndLogin("itflt-op-" + suffix, false);

        Long storedNewcomer = insertFreshClient(
                "ITF" + suffix + "1", Timestamp.from(Instant.now().minus(Duration.ofDays(365))));
        insertClientType(storedNewcomer, "NEWCOMER");
        Long autoByWorkStartDate = insertFreshClient(
                "ITF" + suffix + "2", Timestamp.from(Instant.now().minus(Duration.ofDays(365))));
        insertClientType(autoByWorkStartDate, "VIP");
        setWorkStartDate(autoByWorkStartDate, LocalDate.now().minusMonths(5));
        Long autoByCreatedAt = insertFreshClient("ITF" + suffix + "3", Timestamp.from(Instant.now()));
        Long oldWithoutTypes = insertFreshClient(
                "ITF" + suffix + "4", Timestamp.from(Instant.now().minus(Duration.ofDays(365))));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("clientTypes", "NEWCOMER")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ITF" + suffix + "1")))
                .andExpect(content().string(containsString("ITF" + suffix + "2")))
                .andExpect(content().string(containsString("ITF" + suffix + "3")))
                .andExpect(content().string(not(containsString("ITF" + suffix + "4"))));

        mockMvc.perform(get("/api/v1/clients")
                        .param("search", suffix)
                        .param("clientTypes", "VIP,TECH_PARTNER")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ITF" + suffix + "2")))
                .andExpect(content().string(not(containsString("ITF" + suffix + "1"))))
                .andExpect(content().string(not(containsString("ITF" + suffix + "3"))))
                .andExpect(content().string(not(containsString("ITF" + suffix + "4"))));

        mockMvc.perform(get("/api/v1/clients/" + storedNewcomer).header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"isNewcomer\":false")))
                .andExpect(content().string(containsString("\"clientTypes\":[\"NEWCOMER\"]")));
    }

    private Long insertClient(String kcrCode, String organizationName, String clientType, String[] flags) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, flags, created_at) VALUES (?, ?, ?, ?, ?)",
                kcrCode,
                "123456789012",
                organizationName,
                flags,
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(365))));
        if (clientType != null) {
            jdbcTemplate.update(
                    "INSERT INTO client_client_types (client_id, client_type) VALUES (?, ?)",
                    jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode),
                    clientType);
        }
        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        createdClientIds.add(clientId);
        return clientId;
    }

    private void insertClientType(Long clientId, String clientType) {
        jdbcTemplate.update(
                "INSERT INTO client_client_types (client_id, client_type) VALUES (?, ?)", clientId, clientType);
    }

    private void setWorkStartDate(Long clientId, LocalDate workStartDate) {
        jdbcTemplate.update("UPDATE clients SET work_start_date = ? WHERE id = ?", workStartDate, clientId);
    }

    private LocalDate workStartDate(Long clientId) {
        return jdbcTemplate.queryForObject(
                "SELECT work_start_date FROM clients WHERE id = ?", LocalDate.class, clientId);
    }

    private void rememberCreatedClient(String kcrCode) {
        createdClientIds.add(
                jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode));
    }

    private Long insertFreshClient(String kcrCode, Timestamp createdAt) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, created_at) VALUES (?, ?, ?, ?)",
                kcrCode,
                "123456789012",
                "Client Types Filter Organization",
                createdAt);
        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        createdClientIds.add(clientId);
        return clientId;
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
        return extractField(login.getResponse().getContentAsString(), "accessToken");
    }

    private String inn(Long clientId) {
        return jdbcTemplate.queryForObject("SELECT inn FROM clients WHERE id = ?", String.class, clientId);
    }

    private String organizationName(Long clientId) {
        return jdbcTemplate.queryForObject(
                "SELECT organization_name FROM clients WHERE id = ?", String.class, clientId);
    }

    private String manager(Long clientId) {
        return jdbcTemplate.queryForObject("SELECT manager FROM clients WHERE id = ?", String.class, clientId);
    }

    private String contactEmail(Long clientId) {
        return jdbcTemplate.queryForObject("SELECT contact_email FROM clients WHERE id = ?", String.class, clientId);
    }

    private String kcrCode(Long clientId) {
        return jdbcTemplate.queryForObject("SELECT kcr_code FROM clients WHERE id = ?", String.class, clientId);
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
