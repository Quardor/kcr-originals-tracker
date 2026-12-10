package ru.quard0r.kcrbackend.security;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class InternalTokenImpersonationIntegrationTest {
    private static final String ACCESS_TOKEN_PATTERN = "\"accessToken\"\\s*:\\s*\"([^\"]+)\"";
    private static final String TEST_USER_PATTERN = "^imp-[0-9a-f]{8}$";
    private static final String TEST_CLIENT_PATTERN = "^IMP[0-9a-f]{8}$";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Value("${app.ml.internal-token}")
    private String internalToken;

    @AfterEach
    void wipeTestData() {
        jdbcTemplate.update(
                "DELETE FROM client_events WHERE author_id IN " + "(SELECT id FROM users WHERE username ~ ?)",
                TEST_USER_PATTERN);
        jdbcTemplate.update("DELETE FROM clients WHERE kcr_code ~ ?", TEST_CLIENT_PATTERN);
        jdbcTemplate.update(
                "DELETE FROM refresh_tokens WHERE user_id IN " + "(SELECT id FROM users WHERE username ~ ?)",
                TEST_USER_PATTERN);
        jdbcTemplate.update("DELETE FROM users WHERE username ~ ?", TEST_USER_PATTERN);
    }

    @Test
    void validHeadersActAsUserFromDatabase() throws Exception {
        String suffix = uniqueSuffix();
        String username = "imp-" + suffix;
        Long operatorId = insertUser(username, "OPERATOR");
        Long clientId = insertClient(suffix);

        mockMvc.perform(post("/api/v1/clients/" + clientId + "/take")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, internalToken)
                        .header(InternalTokenImpersonationFilter.USER_ID_HEADER, operatorId))
                .andExpect(status().isOk());

        Long assigneeId =
                jdbcTemplate.queryForObject("SELECT assignee_id FROM clients WHERE id = ?", Long.class, clientId);
        assertEquals(operatorId, assigneeId);
        Long eventAuthorId = jdbcTemplate.queryForObject(
                "SELECT author_id FROM client_events WHERE client_id = ? "
                        + "AND type = 'ASSIGNEE_CHANGED' ORDER BY id DESC LIMIT 1",
                Long.class,
                clientId);
        assertEquals(operatorId, eventAuthorId);
    }

    @Test
    void wrongInternalTokenIsUnauthorized() throws Exception {
        String suffix = uniqueSuffix();
        Long operatorId = insertUser("imp-" + suffix, "OPERATOR");

        mockMvc.perform(get("/api/v1/clients")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, "wrong-" + internalToken)
                        .header(InternalTokenImpersonationFilter.USER_ID_HEADER, operatorId))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("AUTHENTICATION_REQUIRED")));
    }

    @Test
    void unknownUserIdIsUnauthorized() throws Exception {
        String suffix = uniqueSuffix();
        Long maxId = jdbcTemplate.queryForObject("SELECT COALESCE(MAX(id), 0) FROM users", Long.class);
        insertUser("imp-" + suffix, "OPERATOR");

        mockMvc.perform(get("/api/v1/clients")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, internalToken)
                        .header(InternalTokenImpersonationFilter.USER_ID_HEADER, maxId + 1000))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("AUTHENTICATION_REQUIRED")));
    }

    @Test
    void nonNumericUserIdIsUnauthorized() throws Exception {
        String suffix = uniqueSuffix();
        insertUser("imp-" + suffix, "OPERATOR");

        mockMvc.perform(get("/api/v1/clients")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, internalToken)
                        .header(InternalTokenImpersonationFilter.USER_ID_HEADER, "abc"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("AUTHENTICATION_REQUIRED")));
    }

    @Test
    void userIdWithoutTokenGoesThroughJwtChain() throws Exception {
        String suffix = uniqueSuffix();
        Long operatorId = insertUser("imp-" + suffix, "OPERATOR");

        mockMvc.perform(get("/api/v1/clients").header(InternalTokenImpersonationFilter.USER_ID_HEADER, operatorId))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("AUTHENTICATION_REQUIRED")));

        mockMvc.perform(get("/api/v1/clients")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, internalToken))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("AUTHENTICATION_REQUIRED")));
    }

    @Test
    void jwtAccessIsUnchanged() throws Exception {
        String suffix = uniqueSuffix();
        String adminUsername = "imp-" + suffix;
        insertUser(adminUsername, "ADMIN");
        String operatorSuffix = uniqueSuffix();
        insertUser("imp-" + operatorSuffix, "OPERATOR");
        String token = login(adminUsername);

        mockMvc.perform(get("/api/v1/clients").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/clients")).andExpect(status().isUnauthorized());
    }

    @Test
    void roleComesFromDatabase() throws Exception {
        String suffix = uniqueSuffix();
        Long operatorId = insertUser("imp-" + suffix, "OPERATOR");
        String adminSuffix = uniqueSuffix();
        String adminUsername = "imp-" + adminSuffix;
        Long adminId = insertUser(adminUsername, "ADMIN");

        mockMvc.perform(get("/api/v1/users")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, internalToken)
                        .header(InternalTokenImpersonationFilter.USER_ID_HEADER, operatorId))
                .andExpect(status().isForbidden());

        MvcResult adminList = mockMvc.perform(get("/api/v1/users")
                        .header(InternalTokenImpersonationFilter.INTERNAL_TOKEN_HEADER, internalToken)
                        .header(InternalTokenImpersonationFilter.USER_ID_HEADER, adminId))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(adminList.getResponse().getContentAsString().contains(adminUsername));
    }

    private Long insertUser(String username, String role) {
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, ?)",
                username,
                passwordEncoder.encode("password123"),
                username,
                role);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    private Long insertClient(String suffix) {
        String kcrCode = "IMP" + suffix;
        jdbcTemplate.update(
                "INSERT INTO clients (kcr_code, inn, organization_name, stage) " + "VALUES (?, ?, ?, 'IN_POOL')",
                kcrCode,
                "123456789012",
                "Impersonation " + kcrCode);
        return jdbcTemplate.queryForObject("SELECT id FROM clients WHERE kcr_code = ?", Long.class, kcrCode);
    }

    private String login(String username) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = Pattern.compile(ACCESS_TOKEN_PATTERN)
                .matcher(login.getResponse().getContentAsString());
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private String uniqueSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
