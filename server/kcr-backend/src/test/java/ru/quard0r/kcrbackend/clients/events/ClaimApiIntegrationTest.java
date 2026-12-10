package ru.quard0r.kcrbackend.clients.events;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class ClaimApiIntegrationTest {

    private static final Pattern FIELD_PATTERN =
            Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"|\"refreshToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @AfterEach
    void deleteClaimClients() {
        jdbcTemplate.update("DELETE FROM sanctions WHERE claim_id IN ("
                + "SELECT c.id FROM claims c JOIN clients cl ON cl.id = c.client_id WHERE cl.kcr_code LIKE 'CLM%')");
        jdbcTemplate.update(
                "DELETE FROM claims WHERE client_id IN (" + "SELECT id FROM clients WHERE kcr_code LIKE 'CLM%')");
        jdbcTemplate.update("DELETE FROM client_events WHERE client_id IN ("
                + "SELECT id FROM clients WHERE kcr_code LIKE 'CLM%')");
        jdbcTemplate.update("DELETE FROM clients WHERE kcr_code LIKE 'CLM%'");
    }

    private String clmCode(String seed) {
        return "CLM" + String.format("%05d", Math.floorMod(seed.hashCode(), 100000));
    }

    @Test
    void claimAndSanctionFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = clmCode(suffix);
        Long clientId = insertClient(kcrCode);
        String operatorToken = registerAndLogin("clm-op-" + suffix, false);
        String adminToken = registerAndLogin("clm-adm-" + suffix, true);

        mockMvc.perform(post("/api/v1/clients/" + clientId + "/claims")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody()))
                .andExpect(status().isForbidden());

        MvcResult created = mockMvc.perform(post("/api/v1/clients/" + clientId + "/claims")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(claimBody()))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("\"number\":\"ПР-123\"")))
                .andExpect(content().string(containsString("\"status\":\"NEW\"")))
                .andExpect(content().string(containsString("\"sanctions\":[]")))
                .andReturn();
        Long claimId = extractId(created.getResponse().getContentAsString());

        mockMvc.perform(get("/api/v1/clients/" + clientId + "/claims")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(content().string(containsString("ПР-123")));

        mockMvc.perform(get("/api/v1/clients/999999999/claims").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(patch("/api/v1/claims/" + claimId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SENT\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"status\":\"SENT\"")));

        mockMvc.perform(patch("/api/v1/claims/" + claimId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedByClientAt\":\"2026-11-05\",\"status\":\"RECEIVED\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"status\":\"RECEIVED\"")))
                .andExpect(content().string(containsString("\"receivedByClientAt\":\"2026-11-05\"")));

        mockMvc.perform(patch("/api/v1/claims/999999999")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SENT\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("CLAIM_NOT_FOUND")));

        MvcResult sanctionCreated = mockMvc.perform(post("/api/v1/claims/" + claimId + "/sanctions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Уведомление о приостановке\"}"))
                .andExpect(status().isCreated())
                .andExpect(content().string(containsString("\"status\":\"PLANNED\"")))
                .andReturn();
        Long sanctionId = extractSanctionId(sanctionCreated.getResponse().getContentAsString());

        mockMvc.perform(post("/api/v1/claims/999999999/sanctions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Санкция\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(patch("/api/v1/sanctions/" + sanctionId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPLIED\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"status\":\"APPLIED\"")));

        mockMvc.perform(patch("/api/v1/sanctions/999999999")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPLIED\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("SANCTION_NOT_FOUND")));

        mockMvc.perform(post("/api/v1/claims/" + claimId + "/sanctions")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ещё санкция\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/claims/" + claimId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SENT\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_FAILED\"")));

        mockMvc.perform(patch("/api/v1/claims/" + claimId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Обновлённый комментарий\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Обновлённый комментарий")));

        mockMvc.perform(patch("/api/v1/sanctions/" + sanctionId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Приостановка\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"name\":\"Приостановка\"")));

        mockMvc.perform(get("/api/v1/clients/" + clientId + "/claims")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sanctions.length()").value(1))
                .andExpect(content().string(containsString("Приостановка")));

        mockMvc.perform(get("/api/v1/clients/" + clientId + "/events")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(7))
                .andExpect(jsonPath("$.content[0].type").value("SANCTION"))
                .andExpect(jsonPath("$.content[1].type").value("CLAIM"))
                .andExpect(jsonPath("$.content[2].type").value("SANCTION"))
                .andExpect(jsonPath("$.content[3].type").value("SANCTION"))
                .andExpect(jsonPath("$.content[4].type").value("CLAIM"))
                .andExpect(jsonPath("$.content[5].type").value("CLAIM"))
                .andExpect(jsonPath("$.content[6].type").value("CLAIM"))
                .andExpect(content().string(containsString("Претензия №ПР-123 зарегистрирована (статус NEW)")))
                .andExpect(content().string(containsString("Претензия №ПР-123: статус NEW → SENT")))
                .andExpect(content().string(containsString("Претензия №ПР-123: комментарий изменён")))
                .andExpect(content()
                        .string(containsString("Санкция «Приостановка» по претензии №ПР-123: "
                                + "название «Уведомление о приостановке» → «Приостановка»")))
                .andExpect(
                        content()
                                .string(
                                        containsString(
                                                "Санкция «Уведомление о приостановке» по претензии №ПР-123: статус PLANNED → APPLIED")));
    }

    @Test
    void claimListFiltersByStatusAndValidatesParameters() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String kcrCode = clmCode(suffix);
        Long clientId = insertClient(kcrCode);
        String numberNew = "ПР-L-" + suffix + "-1";
        String numberSent = "ПР-L-" + suffix + "-2";
        String operatorToken = registerAndLogin("clm-lst-" + suffix, false);
        jdbcTemplate.update(
                "INSERT INTO claims (client_id, number, claim_date, status, created_at) "
                        + "VALUES (?, ?, '2030-01-15', 'NEW', now())",
                clientId,
                numberNew);
        jdbcTemplate.update(
                "INSERT INTO claims (client_id, number, claim_date, status, created_at) "
                        + "VALUES (?, ?, '2030-02-20', 'SENT', now())",
                clientId,
                numberSent);

        String all = mockMvc.perform(get("/api/v1/claims").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(all.contains(numberNew));
        assertTrue(all.contains(numberSent));
        assertTrue(all.contains(kcrCode));
        assertTrue(all.contains("\"claimId\":"));

        String onlyNew = mockMvc.perform(
                        get("/api/v1/claims").param("status", "NEW").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(onlyNew.contains(numberNew));
        assertFalse(onlyNew.contains(numberSent));

        String newerFirst = mockMvc.perform(get("/api/v1/claims")
                        .param("status", "SENT,NEW")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(newerFirst.indexOf(numberSent) < newerFirst.indexOf(numberNew));

        mockMvc.perform(get("/api/v1/claims")
                        .param("status", "WRONG")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("INVALID_REQUEST_PARAMETER")));

        mockMvc.perform(get("/api/v1/claims").param("limit", "501").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));
    }

    private String claimBody() {
        return "{\"number\":\"ПР-123\",\"claimDate\":\"2026-11-01\","
                + "\"incidentNumber\":\"INC-77\",\"comment\":\"Долг за 3 квартал\"}";
    }

    private Long extractId(String json) {
        Matcher matcher = Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(json);
        if (matcher.find()) {
            return Long.parseLong(matcher.group(1));
        }
        throw new IllegalStateException("no id in response: " + json);
    }

    private Long extractSanctionId(String json) {
        Matcher matcher = Pattern.compile("\"sanctions\"\\s*:\\s*\\[\\s*\\{\"id\"\\s*:\\s*(\\d+)")
                .matcher(json);
        if (matcher.find()) {
            return Long.parseLong(matcher.group(1));
        }
        throw new IllegalStateException("no sanction id in response: " + json);
    }

    private Long insertClient(String kcrCode) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name) VALUES (?, ?, ?)",
                kcrCode,
                "123456789012",
                "Claim Organization");
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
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
