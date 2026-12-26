package pt.psoft.g1.psoftg1.contract.integration;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import pt.psoft.g1.psoftg1.auth.api.AuthRequest;
import pt.psoft.g1.psoftg1.testutils.UserTestDataFactory;
import pt.psoft.g1.psoftg1.usermanagement.infrastructure.repositories.impl.SpringDataUserRepository;

import java.util.Map;

/**
 * Verifies the contract the library service wrote (UsersContractIntegrationTest there) against this service, running
 * with its database and security. ../contracts.sh also runs it against the versions that are deployed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:contract")
@Provider("users")
@PactFolder("../contracts")
class LibraryContractIntegrationTest {
    private static final String PASSWORD = "Test12345_";

    @LocalServerPort
    private int port;
    @Autowired
    private UserTestDataFactory users;
    @Autowired
    private SpringDataUserRepository repository;
    @Autowired
    private TestRestTemplate http;

    @BeforeEach
    void startClean(final PactVerificationContext context) {
        repository.deleteAll();
        context.setTarget(new HttpTestTarget("localhost", port));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void honoursTheContract(final PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("a reader is logged in")
    Map<String, Object> aReaderIsLoggedIn() {
        users.createUser("ana@mail.pt", "Ana Silva", PASSWORD);
        final String token = http.postForEntity("/api/public/login", new AuthRequest("ana@mail.pt", PASSWORD), Void.class)
                .getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return Map.of("token", token);
    }

    @State("the username taken@mail.pt exists")
    void theUsernameIsTaken() {
        users.createUser("taken@mail.pt", "Rui Costa", PASSWORD);
    }
}
