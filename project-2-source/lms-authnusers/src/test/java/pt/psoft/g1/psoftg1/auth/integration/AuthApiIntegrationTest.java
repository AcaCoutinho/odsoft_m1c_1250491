package pt.psoft.g1.psoftg1.auth.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import pt.psoft.g1.psoftg1.auth.api.AuthRequest;
import pt.psoft.g1.psoftg1.testutils.JsonHelper;
import pt.psoft.g1.psoftg1.testutils.UserTestDataFactory;
import pt.psoft.g1.psoftg1.usermanagement.api.UserView;
import pt.psoft.g1.psoftg1.usermanagement.model.Role;
import pt.psoft.g1.psoftg1.usermanagement.services.CreateUserRequest;

import static java.lang.System.currentTimeMillis;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Integration test of the public authentication API (HTTP -> AuthApi -> UserService -> database), without doubles.
 * <p>Based on https://github.com/Yoh0xFF/java-spring-security-example
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthApiIntegrationTest {

    private final MockMvc mockMvc;
    private final ObjectMapper objectMapper;
    private final UserTestDataFactory userTestDataFactory;

    private final String password = "Test12345_";

    @Autowired
    public AuthApiIntegrationTest(final MockMvc mockMvc, final ObjectMapper objectMapper,
                                  final UserTestDataFactory userTestDataFactory) {
        this.mockMvc = mockMvc;
        this.objectMapper = objectMapper;
        this.userTestDataFactory = userTestDataFactory;
    }

    @Test
    void testLoginSuccess() throws Exception {
        final UserView userView = userTestDataFactory
                .createUser(String.format("test.user.%d@nix.io", currentTimeMillis()), "Test User", password);

        final AuthRequest request = new AuthRequest(userView.getUsername(), password);

        final MvcResult createResult = this.mockMvc
                .perform(post("/api/public/login").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, request)))
                .andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.AUTHORIZATION)).andReturn();

        final UserView authUserView = JsonHelper.fromJson(objectMapper, createResult.getResponse().getContentAsString(),
                UserView.class);
        assertEquals(userView.getId(), authUserView.getId(), "User ids must match!");
    }

    @Test
    void testLoginFail() throws Exception {
        final UserView userView = userTestDataFactory
                .createUser(String.format("test.user.%d@nix.io", currentTimeMillis()), "Test User", password);

        final AuthRequest request = new AuthRequest(userView.getUsername(), "zxc");

        this.mockMvc
                .perform(post("/api/public/login").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, request)))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void testLoginUnknownUserFail() throws Exception {
        final AuthRequest request = new AuthRequest("nobody@nix.io", password);

        this.mockMvc
                .perform(post("/api/public/login").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, request)))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void testRegisterSuccess() throws Exception {
        final CreateUserRequest goodRequest = new CreateUserRequest(
                String.format("test.user.%d@nix.com", currentTimeMillis()), "Test User A", password);
        goodRequest.setRole(Role.READER);

        final MvcResult createResult = this.mockMvc.perform(post("/api/public/register")
                        .contentType(MediaType.APPLICATION_JSON).content(JsonHelper.toJson(objectMapper, goodRequest)))
                .andExpect(status().isOk()).andReturn();

        final UserView userView = JsonHelper.fromJson(objectMapper, createResult.getResponse().getContentAsString(),
                UserView.class);
        assertNotNull(userView.getId(), "User id must not be null!");
        assertEquals(goodRequest.getName(), userView.getFullName(), "User fullname  update isn't applied!");
    }

    @Test
    void testRegisterFail() throws Exception {
        final CreateUserRequest badRequest = new CreateUserRequest("invalid.username", "", "");

        this.mockMvc
                .perform(post("/api/public/register").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, badRequest)))
                .andExpect(status().isBadRequest()).andExpect(content().string(containsString("must not be blank")));
    }

    @Test
    void testRegisterDuplicateUsernameFail() throws Exception {
        final UserView existing = userTestDataFactory
                .createUser(String.format("test.user.%d@nix.io", currentTimeMillis()), "Test User", password);
        final CreateUserRequest duplicate = new CreateUserRequest(existing.getUsername(), "Other User", password);
        duplicate.setRole(Role.READER);

        this.mockMvc
                .perform(post("/api/public/register").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, duplicate)))
                .andExpect(status().isConflict());
    }

    @Test
    void testRegisteredUserCanLogin() throws Exception {
        final CreateUserRequest register = new CreateUserRequest(
                String.format("test.user.%d@nix.com", currentTimeMillis()), "Test User C", password);
        register.setRole(Role.READER);
        this.mockMvc.perform(post("/api/public/register").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, register)))
                .andExpect(status().isOk());

        this.mockMvc
                .perform(post("/api/public/login").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, new AuthRequest(register.getUsername(), password))))
                .andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.AUTHORIZATION));
    }

    // Security: a public endpoint must not grant privileged roles
    @Test
    void testRegisterAsLibrarianFail() throws Exception {
        final CreateUserRequest request = new CreateUserRequest(
                String.format("test.user.%d@nix.com", currentTimeMillis()), "Test User B", password);
        request.setRole(Role.LIBRARIAN);

        this.mockMvc
                .perform(post("/api/public/register").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, request)))
                .andExpect(status().is4xxClientError());
    }

    private String loginToken(final String username, final String pass) throws Exception {
        return this.mockMvc.perform(post("/api/public/login").contentType(MediaType.APPLICATION_JSON)
                        .content(JsonHelper.toJson(objectMapper, new AuthRequest(username, pass))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.AUTHORIZATION);
    }

    // Own account: endpoints used by the library service with the user's token

    @Test
    void testOwnAccountRequiresAToken() throws Exception {
        this.mockMvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void testOwnAccountIsReadAndChangedWithTheUsersToken() throws Exception {
        final String username = String.format("own.%d@nix.io", System.nanoTime());
        final UserView user = userTestDataFactory.createUser(username, "Test User", password);
        final String token = loginToken(username, password);

        this.mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId()))
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.fullName").value("Test User"));

        this.mockMvc.perform(patch("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new." + username + "\",\"password\":\"Changed12_\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId()))
                .andExpect(jsonPath("$.fullName").value("Test User"));
        loginToken("new." + username, "Changed12_");
    }

    @Test
    void testOwnAccountRejectsAUsedUsernameAndAWeakPassword() throws Exception {
        final String username = String.format("own.%d@nix.io", System.nanoTime());
        userTestDataFactory.createUser(username, "Test User", password);
        userTestDataFactory.createUser("other." + username, "Other User", password);
        final String token = loginToken(username, password);

        this.mockMvc.perform(patch("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"other." + username + "\"}"))
                .andExpect(status().isConflict());
        this.mockMvc.perform(patch("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"weak\"}"))
                .andExpect(status().isBadRequest());
    }
}
