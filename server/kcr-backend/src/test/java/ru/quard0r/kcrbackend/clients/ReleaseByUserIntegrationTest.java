package ru.quard0r.kcrbackend.clients;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class ReleaseByUserIntegrationTest {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern RELEASED_COUNT_PATTERN = Pattern.compile("\"releasedCount\"\\s*:\\s*(\\d+)");
    private static final String OPERATOR_DISPLAY_NAME =
            "\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440 \u0422\u0435\u0441\u0442\u043e\u0432\u044b\u0439";
    private static final String RELEASE_COMMENT =
            "\u041e\u0442\u0432\u0435\u0442\u0441\u0442\u0432\u0435\u043d\u043d\u044b\u0439: \u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440 \u0422\u0435\u0441\u0442\u043e\u0432\u044b\u0439 \u2192 \u043e\u0441\u0432\u043e\u0431\u043e\u0436\u0434\u0451\u043d";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<Long> createdClientIds = new ArrayList<>();
    private final List<String> createdUsernames = new ArrayList<>();

    private String adminToken;
    private String operatorToken;
    private Long operatorId;

    @BeforeEach
    void seedUsers() throws Exception {
        adminToken = seedAndLogin("radm-" + suffix());
        String operatorUsername = "rop-" + suffix();
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, 'OPERATOR')",
                operatorUsername,
                passwordEncoder.encode("password123"),
                OPERATOR_DISPLAY_NAME);
        createdUsernames.add(operatorUsername);
        operatorId =
                jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, operatorUsername);
        operatorToken = login(operatorUsername);
    }

    @AfterEach
    void deleteSeededData() {
        for (Long clientId : createdClientIds) {
            jdbcTemplate.update("DELETE FROM client_events WHERE client_id = ?", clientId);
            jdbcTemplate.update("DELETE FROM clients WHERE id = ?", clientId);
        }
        for (String username : createdUsernames) {
            jdbcTemplate.update(
                    "DELETE FROM refresh_tokens WHERE user_id IN " + "(SELECT id FROM users WHERE username = ?)",
                    username);
            jdbcTemplate.update("DELETE FROM users WHERE username = ?", username);
        }
    }

    @Test
    void releaseByUserFreesClientsKeepsStageAndRecordsEvents() throws Exception {
        String kcrCode = uniqueCode();
        Long clientId = insertClient(kcrCode, "IN_POOL", null);
        mockMvc.perform(post("/api/v1/clients/" + clientId + "/take")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk());

        MvcResult release = mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + operatorId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(operatorId))
                .andExpect(jsonPath("$.releasedCount").value(1))
                .andReturn();

        mockMvc.perform(get("/api/v1/clients?assigneeId=" + operatorId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.content").isEmpty());

        assertEquals(
                "FIRST_CALL",
                jdbcTemplate.queryForObject("SELECT stage FROM clients WHERE id = ?", String.class, clientId));
        Integer releaseEvents = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM client_events WHERE client_id = ? "
                        + "AND type = 'ASSIGNEE_CHANGED' AND comment = ?",
                Integer.class,
                clientId,
                RELEASE_COMMENT);
        assertEquals(1, releaseEvents);
        assertEquals(extractReleasedCount(release.getResponse().getContentAsString()), releaseEvents.intValue());
    }

    @Test
    void releaseByUserReturnsZeroForUserWithoutClients() throws Exception {
        mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + operatorId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasedCount").value(0));
    }

    @Test
    void releaseByUserReturnsNotFoundForUnknownUser() throws Exception {
        mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":999999999}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("USER_NOT_FOUND")));
    }

    @Test
    void releaseByUserIsForbiddenForOperator() throws Exception {
        mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + operatorId + "}"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("ACCESS_DENIED")));
    }

    @Test
    void releasedClientCanBeAssignedToAnotherUserViaAdmin() throws Exception {
        String kcrCode = uniqueCode();
        Long clientId = insertClient(kcrCode, "IN_POOL", null);
        mockMvc.perform(post("/api/v1/clients/" + clientId + "/take")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/clients/release-by-user")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + operatorId + "}"))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/v1/clients/" + clientId + "/assignment")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + operatorId + "}"))
                .andExpect(status().isOk())
                .andExpect(
                        content()
                                .string(
                                        containsString(
                                                "\"assigneeDisplayName\":\"\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440 \u0422\u0435\u0441\u0442\u043e\u0432\u044b\u0439\"")));
    }

    private String seedAndLogin(String username) throws Exception {
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, 'ADMIN')",
                username,
                passwordEncoder.encode("password123"),
                username);
        createdUsernames.add(username);
        return login(username);
    }

    private String login(String username) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = TOKEN_PATTERN.matcher(login.getResponse().getContentAsString());
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private int extractReleasedCount(String json) {
        Matcher matcher = RELEASED_COUNT_PATTERN.matcher(json);
        assertTrue(matcher.find());
        return Integer.parseInt(matcher.group(1));
    }

    private Long insertClient(String kcrCode, String stage, Long assigneeId) {
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage, assignee_id) VALUES (?, ?, ?, ?, ?)",
                kcrCode,
                "123456789012",
                "Release Organization",
                stage,
                assigneeId);
        Long clientId = jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
        createdClientIds.add(clientId);
        return clientId;
    }

    private String uniqueCode() {
        return "REL"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 9).toUpperCase(Locale.ROOT);
    }

    private String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
