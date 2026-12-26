package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.auth.JwtService;
import com.krikbuzz.live.auth.Role;
import com.krikbuzz.live.auth.User;
import com.krikbuzz.live.auth.UserPrincipal;
import com.krikbuzz.live.auth.UserRepository;
import com.krikbuzz.live.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase1IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AppProperties appProperties;

    @Test
    void testProfileEnablesDeterministicAiMock() {
        assertThat(appProperties.ai().mock()).isTrue();
    }

    @Test
    void healthCheckReturnsOkWithoutAuth() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void signupCreatesFanWithHashedPasswordAndValidJwtIgnoringClientRole() throws Exception {
        String email = uniqueEmail("fan-signup");
        String password = "StrongFanPassword123!";
        String body = objectMapper.writeValueAsString(Map.of(
                "email", "  " + email.toUpperCase() + "  ",
                "password", password,
                "name", "Test Fan",
                "role", "ADMIN"
        ));

        MvcResult result = mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.user.id").isString())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.name").value("Test Fan"))
                .andExpect(jsonPath("$.user.role").value("FAN"))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        String token = json.get("token").asText();
        Optional<UserPrincipal> parsed = jwtService.parseToken(token);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().email()).isEqualTo(email);
        assertThat(parsed.get().role()).isEqualTo(Role.FAN);

        User stored = userRepository.findByEmail(email).orElseThrow();
        assertThat(stored.getRole()).isEqualTo(Role.FAN);
        assertThat(stored.getPasswordHash()).isNotEqualTo(password);
        assertThat(passwordEncoder.matches(password, stored.getPasswordHash())).isTrue();
    }

    @Test
    void signupRejectsDuplicateEmailIgnoringCase() throws Exception {
        String email = uniqueEmail("duplicate");
        String firstBody = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", "Password123!",
                "name", "First User"
        ));
        String duplicateBody = objectMapper.writeValueAsString(Map.of(
                "email", email.toUpperCase(),
                "password", "Password456!",
                "name", "Second User"
        ));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstBody))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicateBody))
                .andExpect(status().isConflict());
    }

    @Test
    void loginReturnsValidJwtAndRejectsBadPassword() throws Exception {
        String email = uniqueEmail("login-fan");
        String password = "FanLoginPass123!";
        signupFan(email, password, "Login Fan");

        String loginBody = objectMapper.writeValueAsString(Map.of(
                "email", email.toUpperCase(),
                "password", password
        ));

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.role").value("FAN"))
                .andReturn();

        String token = objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
        assertThat(jwtService.parseToken(token))
                .isPresent()
                .get()
                .extracting(UserPrincipal::role)
                .isEqualTo(Role.FAN);

        String badPasswordBody = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", "WrongPassword!"
        ));
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badPasswordBody))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedRoutesRejectMissingAndInvalidTokens() throws Exception {
        mockMvc.perform(post("/api/matches/demo/simulate"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        mockMvc.perform(post("/api/matches/demo/simulate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not.a.valid.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        mockMvc.perform(get("/api/matches/demo/unknown"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void fanGetsForbiddenAndAdminGetsOkOnSimulate() throws Exception {
        String fanToken = signupFan(uniqueEmail("sim-fan"), "FanPassword123!", "Sim Fan");
        String adminToken = login(appProperties.admin().email(), appProperties.admin().password());

        assertThat(jwtService.parseToken(adminToken))
                .isPresent()
                .get()
                .extracting(UserPrincipal::role)
                .isEqualTo(Role.ADMIN);

        mockMvc.perform(post("/api/matches/demo/simulate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Forbidden"));

        mockMvc.perform(post("/api/matches/demo/simulate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.matchId").value("demo"));
    }

    @Test
    void flywaySchemaTablesAndConstraintsAreEnforced() {
        String matchId = "schema-test-" + UUID.randomUUID().toString().substring(0, 8);
        UUID userId = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO users (id, email, password_hash, name, role) VALUES (?, ?, ?, ?, ?)",
                userId, uniqueEmail("schema-user"), "hashed", "Schema User", "FAN"
        );
        jdbcTemplate.update(
                "INSERT INTO matches (id, title, team_a, team_b) VALUES (?, ?, ?, ?)",
                matchId, "IND vs AUS", "IND", "AUS"
        );
        jdbcTemplate.update(
                """
                INSERT INTO balls (match_id, seq, innings, over_number, ball_in_over, batter, bowler, runs_batter, extras, is_legal, is_wicket)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                matchId, 1, 1, 0, 1, "Kohli", "Starc", 4, 0, true, false
        );
        jdbcTemplate.update(
                """
                INSERT INTO predictions (match_id, user_id, innings, over_number, bucket)
                VALUES (?, ?, ?, ?, ?)
                """,
                matchId, userId, 1, 1, "6-10"
        );
        jdbcTemplate.update(
                """
                INSERT INTO chat_messages (match_id, user_id, user_name, text)
                VALUES (?, ?, ?, ?)
                """,
                matchId, userId, "Schema User", "Great shot!"
        );

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO users (id, email, password_hash, name, role) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), uniqueEmail("bad-role"), "hashed", "Bad Role", "SUPERADMIN"
        )).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO balls (match_id, seq, innings, over_number, ball_in_over, batter, bowler)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                matchId, 1, 1, 0, 2, "Rohit", "Starc"
        )).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO predictions (match_id, user_id, innings, over_number, bucket)
                VALUES (?, ?, ?, ?, ?)
                """,
                matchId, userId, 1, 1, "0-5"
        )).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO predictions (match_id, user_id, innings, over_number, bucket)
                VALUES (?, ?, ?, ?, ?)
                """,
                matchId, userId, 1, 2, "99+"
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    private String signupFan(String email, String password, String name) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", password,
                "name", name
        ));
        MvcResult result = mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private String login(String email, String password) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", password
        ));
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }
}
