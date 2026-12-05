package ru.quard0r.kcrbackend.common.error;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ErrorContractIntegrationTest
{

    private static final Pattern FIELD_PATTERN = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void operatorCallingAdminEndpointReceivesForbiddenWithAccessDeniedBody() throws Exception
    {
        String operatorToken = registerAndLogin("iterr-op-" + uniqueSuffix(), false);

        mockMvc.perform(get("/api/v1/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.message").value("Access denied"));
    }

    @Test
    void unsupportedMethodOnExistingRouteReceivesMethodNotAllowedBody() throws Exception
    {
        String operatorToken = registerAndLogin("iterr-mth-" + uniqueSuffix(), false);

        mockMvc.perform(put("/api/v1/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + operatorToken))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void jsonBodyOnMultipartImportEndpointReceivesUnsupportedMediaTypeBody() throws Exception
    {
        String adminToken = registerAndLogin("iterr-med-" + uniqueSuffix(), true);

        mockMvc.perform(post("/api/v1/import/clients/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void multipartWithoutFilePartReceivesBadRequestWithImportFileRequired() throws Exception
    {
        String adminToken = registerAndLogin("iterr-prt-" + uniqueSuffix(), true);

        mockMvc.perform(multipart("/api/v1/import/clients/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_FILE_REQUIRED"));
    }

    @Test
    void requestWithoutTokenReceivesUnauthorizedWithWwwAuthenticateBearer() throws Exception
    {
        mockMvc.perform(get("/api/v1/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    private String uniqueSuffix()
    {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private String registerAndLogin(String username, boolean promoteToAdmin) throws Exception
    {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isCreated());
        if (promoteToAdmin)
        {
            jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE username = ?", username);
        }
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return extractAccessToken(login.getResponse().getContentAsString());
    }

    private String extractAccessToken(String json)
    {
        Matcher matcher = FIELD_PATTERN.matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }
}
