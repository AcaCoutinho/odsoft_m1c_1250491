package pt.psoft.g1.psoftg1.contract.integration;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import pt.psoft.g1.psoftg1.auth.api.AuthRequest;
import pt.psoft.g1.psoftg1.testutils.UserTestDataFactory;

/** Verifies that a token issued by the login has the claims the library reads (TokenContractIntegrationTest there). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:token-contract")
@Provider("users-tokens")
@PactFolder("../contracts")
class TokenContractIntegrationTest {
    @Autowired
    private UserTestDataFactory users;
    @Autowired
    private TestRestTemplate http;

    @BeforeEach
    void setTarget(final PactVerificationContext context) {
        context.setTarget(new MessageTestTarget());
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void honoursTheContract(final PactVerificationContext context) {
        context.verifyInteraction();
    }

    @PactVerifyProvider("the claims of a reader's token")
    String claimsOfAReadersToken() throws Exception {
        final AuthRequest login = new AuthRequest("ana@mail.pt", "Test12345_");
        users.createUser(login.getUsername(), "Ana Silva", login.getPassword());
        final String token = http.postForEntity("/api/public/login", login, Void.class)
                .getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return SignedJWT.parse(token).getJWTClaimsSet().toString();
    }
}
