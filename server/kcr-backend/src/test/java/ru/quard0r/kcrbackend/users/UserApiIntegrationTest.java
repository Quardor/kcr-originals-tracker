package ru.quard0r.kcrbackend.users;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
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
class UserApiIntegrationTest {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<String> createdUsernames = new ArrayList<>();

    private String adminToken;

    @BeforeEach
    void seedAdmin() throws Exception {
        adminToken = seedAndLogin("uadm-" + suffix(), "ADMIN", "uadm");
    }

    @AfterEach
    void deleteSeededUsers() {
        for (String username : createdUsernames) {
            jdbcTemplate.update(
                    "DELETE FROM refresh_tokens WHERE user_id IN " + "(SELECT id FROM users WHERE username = ?)",
                    username);
            jdbcTemplate.update(
                    "DELETE FROM client_events WHERE author_id IN " + "(SELECT id FROM users WHERE username = ?)",
                    username);
            jdbcTemplate.update("DELETE FROM users WHERE username = ?", username);
        }
    }

    @Test
    void adminCreatesUserThatAppearsInListAndCanLogin() throws Exception {
        String username = "uop-create-" + suffix();
        mockMvc.perform(post("/api/v1/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\","
                                + "\"displayName\":\"\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\",\"email\":\""
                                + username + "@mail.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.displayName")
                        .value("\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440"))
                .andExpect(jsonPath("$.role").value("OPERATOR"));
        createdUsernames.add(username);

        mockMvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(
                        content()
                                .string(
                                        containsString(
                                                "\"displayName\":\"\u041d\u043e\u0432\u044b\u0439 \u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"")))
                .andExpect(content().string(containsString("\"username\":\"" + username + "\"")));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void operatorCannotCreateUsers() throws Exception {
        String operatorToken = seedAndLogin("uop-forb-" + suffix(), "OPERATOR", "uop-forb");

        mockMvc.perform(post("/api/v1/users")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"uop-other-" + suffix() + "\",\"password\":\"password123\","
                                + "\"displayName\":\"\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("ACCESS_DENIED")));
    }

    @Test
    void anonymousCannotCreateUsers() throws Exception {
        mockMvc.perform(post("/api/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"uop-anon-" + suffix() + "\",\"password\":\"password123\","
                                + "\"displayName\":\"\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createUserRejectsDuplicateUsernameWithConflict() throws Exception {
        String username = "uop-dup-" + suffix();
        mockMvc.perform(post("/api/v1/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\","
                                + "\"displayName\":\"\u041e\u043f\u0435\u0440\u0430\u0442\u043e\u0440\"}"))
                .andExpect(status().isCreated());
        createdUsernames.add(username);

        mockMvc.perform(post("/api/v1/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username.toUpperCase() + "\",\"password\":\"password123\","
                                + "\"displayName\":\"\u0414\u0443\u0431\u043b\u044c\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("USERNAME_ALREADY_TAKEN")));
    }

    @Test
    void createUserRejectsInvalidPayloadWithValidationFailed() throws Exception {
        mockMvc.perform(post("/api/v1/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"uop-bad-" + suffix() + "\",\"password\":\"short\","
                                + "\"displayName\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("VALIDATION_FAILED")));
    }

    private String seedAndLogin(String username, String role, String displayName) throws Exception {
        jdbcTemplate.update(
                "INSERT INTO users (username, password, display_name, role) VALUES (?, ?, ?, ?)",
                username,
                passwordEncoder.encode("password123"),
                displayName,
                role);
        createdUsernames.add(username);
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Matcher matcher = TOKEN_PATTERN.matcher(login.getResponse().getContentAsString());
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
