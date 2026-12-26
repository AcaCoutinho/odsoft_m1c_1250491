package pt.psoft.g1.psoftg1.external.integration;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.dsl.PactDslJsonRootValue;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.RequestResponsePact;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.annotations.PactDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.client.RestClient;
import pt.psoft.g1.psoftg1.exceptions.ConflictException;
import pt.psoft.g1.psoftg1.external.service.AuthAccount;
import pt.psoft.g1.psoftg1.external.service.AuthServiceClient;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the library needs from the REST API of the users service. The real {@link AuthServiceClient} runs against a
 * Pact mock server, which writes the contract to project-2-source/contracts: commit that file when it changes.
 * The users service verifies it in LibraryContractIntegrationTest.
 */
@ExtendWith(PactConsumerTestExt.class)
@PactDirectory("../contracts")
@PactTestFor(providerName = "users", pactVersion = PactSpecVersion.V3)
class UsersContractIntegrationTest {
    private static final String REGISTER = "/api/public/register";
    private static final String ME = "/api/users/me";
    private static final String NEW_USER = "new@mail.pt";
    private static final String TAKEN_USER = "taken@mail.pt";
    private static final String PASSWORD = "Anaanaana!1";
    private static final String WEAK_PASSWORD = "fraca";
    private static final String TOKEN = "token";
    private static final String READER_EXISTS = "a reader is logged in";
    private static final String USERNAME_TAKEN = "the username taken@mail.pt exists";
    private static final Map<String, String> JSON = Map.of("Content-Type", "application/json");

    @Pact(consumer = "library")
    RequestResponsePact register(final PactDslWithProvider pact) {
        return pact.uponReceiving("the registration of a reader")
                .method("POST").path(REGISTER).headers(JSON).body(registration(NEW_USER, PASSWORD))
                .willRespondWith().status(200).body(account(NEW_USER, "Ana Silva"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "register")
    void registersAReader(final MockServer users) {
        assertEquals(new AuthAccount(1L, NEW_USER, "Ana Silva"),
                client(users).registerReader(NEW_USER, PASSWORD, "Ana Silva"));
    }

    @Pact(consumer = "library")
    RequestResponsePact registerTaken(final PactDslWithProvider pact) {
        return pact.given(USERNAME_TAKEN).uponReceiving("a registration with a username that exists")
                .method("POST").path(REGISTER).headers(JSON).body(registration(TAKEN_USER, PASSWORD))
                .willRespondWith().status(409)
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "registerTaken")
    void aTakenUsernameIsAConflict(final MockServer users) {
        assertThrows(ConflictException.class, () -> client(users).registerReader(TAKEN_USER, PASSWORD, "Ana Silva"));
    }

    @Pact(consumer = "library")
    RequestResponsePact registerInvalid(final PactDslWithProvider pact) {
        return pact.uponReceiving("a registration with a weak password")
                .method("POST").path(REGISTER).headers(JSON).body(registration(NEW_USER, WEAK_PASSWORD))
                .willRespondWith().status(400).body(details())
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "registerInvalid")
    void anInvalidRegistrationShowsTheDetails(final MockServer users) {
        final var e = assertThrows(IllegalArgumentException.class,
                () -> client(users).registerReader(NEW_USER, WEAK_PASSWORD, "Ana Silva"));
        assertTrue(e.getMessage().contains("the reason"));
    }

    @Pact(consumer = "library")
    RequestResponsePact getAccount(final PactDslWithProvider pact) {
        return pact.given(READER_EXISTS).uponReceiving("a request for the token owner's account")
                .method("GET").path(ME).headerFromProviderState("Authorization", "Bearer ${token}", "Bearer " + TOKEN)
                .willRespondWith().status(200).body(account("ana@mail.pt", "Ana Silva"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "getAccount")
    void readsTheAccount(final MockServer users) {
        assertEquals(new AuthAccount(1L, "ana@mail.pt", "Ana Silva"), client(users).getOwnAccount(TOKEN));
    }

    @Pact(consumer = "library")
    RequestResponsePact getAccountUnauthorized(final PactDslWithProvider pact) {
        return pact.uponReceiving("a request for an account with an invalid token")
                .method("GET").path(ME).headers(Map.of("Authorization", "Bearer not-a-token"))
                .willRespondWith().status(401)
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "getAccountUnauthorized")
    void anInvalidTokenIsDenied(final MockServer users) {
        assertThrows(AccessDeniedException.class, () -> client(users).getOwnAccount("not-a-token"));
    }

    @Pact(consumer = "library")
    RequestResponsePact updateAccount(final PactDslWithProvider pact) {
        return pact.given(READER_EXISTS).uponReceiving("a change of username, password and name")
                .method("PATCH").path(ME).headers(JSON)
                .headerFromProviderState("Authorization", "Bearer ${token}", "Bearer " + TOKEN)
                .body(new PactDslJsonBody().stringValue("username", NEW_USER).stringValue("password", PASSWORD)
                        .stringValue("fullName", "Ana Costa"))
                .willRespondWith().status(200).body(account(NEW_USER, "Ana Costa"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "updateAccount")
    void updatesTheAccount(final MockServer users) {
        assertEquals(new AuthAccount(1L, NEW_USER, "Ana Costa"),
                client(users).updateOwnAccount(TOKEN, NEW_USER, PASSWORD, "Ana Costa"));
    }

    @Pact(consumer = "library")
    RequestResponsePact updateTaken(final PactDslWithProvider pact) {
        return pact.given(READER_EXISTS).given(USERNAME_TAKEN).uponReceiving("a change to a username that exists")
                .method("PATCH").path(ME).headers(JSON)
                .headerFromProviderState("Authorization", "Bearer ${token}", "Bearer " + TOKEN)
                .body(new PactDslJsonBody().stringValue("username", TAKEN_USER))
                .willRespondWith().status(409)
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "updateTaken")
    void aChangeToATakenUsernameIsAConflict(final MockServer users) {
        assertThrows(ConflictException.class, () -> client(users).updateOwnAccount(TOKEN, TAKEN_USER, null, null));
    }

    @Pact(consumer = "library")
    RequestResponsePact updateInvalid(final PactDslWithProvider pact) {
        return pact.given(READER_EXISTS).uponReceiving("a change to a weak password")
                .method("PATCH").path(ME).headers(JSON)
                .headerFromProviderState("Authorization", "Bearer ${token}", "Bearer " + TOKEN)
                .body(new PactDslJsonBody().stringValue("password", WEAK_PASSWORD))
                .willRespondWith().status(400).body(details())
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "updateInvalid")
    void anInvalidChangeShowsTheDetails(final MockServer users) {
        final var e = assertThrows(IllegalArgumentException.class,
                () -> client(users).updateOwnAccount(TOKEN, null, WEAK_PASSWORD, null));
        assertTrue(e.getMessage().contains("the reason"));
    }

    private static AuthServiceClient client(final MockServer users) {
        return new AuthServiceClient(RestClient.builder(), users.getUrl());
    }

    private static PactDslJsonBody registration(final String username, final String password) {
        return new PactDslJsonBody().stringValue("username", username).stringValue("password", password)
                .stringValue("name", "Ana Silva").stringValue("role", "READER");
    }

    // Only the fields the library reads: the users service is free to add others
    private static PactDslJsonBody account(final String username, final String fullName) {
        return new PactDslJsonBody().stringMatcher("id", "\\d+", "1").stringValue("username", username)
                .stringValue("fullName", fullName);
    }

    private static DslPart details() {
        return new PactDslJsonBody().minArrayLike("details", 1, PactDslJsonRootValue.stringType("the reason"), 1);
    }
}
