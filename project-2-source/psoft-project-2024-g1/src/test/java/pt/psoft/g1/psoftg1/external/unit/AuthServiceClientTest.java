package pt.psoft.g1.psoftg1.external.unit;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import pt.psoft.g1.psoftg1.exceptions.ConflictException;
import pt.psoft.g1.psoftg1.external.service.AuthServiceClient;
import pt.psoft.g1.psoftg1.testutils.AuthServiceStub;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Test of {@link AuthServiceClient} over real HTTP against {@link AuthServiceStub}.
 */
class AuthServiceClientTest {
    private static final String PASSWORD = "Anaanaana!1";
    private final AuthServiceClient client = new AuthServiceClient(RestClient.builder(), AuthServiceStub.url());

    @Test
    void registersReadsAndUpdatesAnAccount() {
        final var created = client.registerReader("cliente@mail.pt", PASSWORD, "Ana Silva");
        final String token = AuthServiceStub.login("cliente@mail.pt", PASSWORD);
        assertEquals(created, client.getOwnAccount(token));

        final var updated = client.updateOwnAccount(token, null, null, "Ana Costa");
        assertEquals(created.id(), updated.id());
        assertEquals("cliente@mail.pt", updated.username());
        assertEquals("Ana Costa", updated.fullName());
    }

    @Test
    void errorsBecomeTheExceptionsOfThisService() {
        assertThrows(ConflictException.class, () -> client.registerReader("maria@gmail.com", PASSWORD, "Maria"));
        final var weak = assertThrows(IllegalArgumentException.class,
                () -> client.registerReader("fraca@mail.pt", "fraca", "Ana"));
        assertTrue(weak.getMessage().contains("Given Password is not valid"));
        assertThrows(AccessDeniedException.class, () -> client.getOwnAccount("not-a-token"));
    }

    @Test
    void serviceDownBecomes503() {
        final var down = new AuthServiceClient(RestClient.builder(), "http://localhost:1");
        final var e = assertThrows(ResponseStatusException.class, () -> down.getOwnAccount("token"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
    }
}
