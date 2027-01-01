package pt.psoft.g1.psoftg1.external.integration;

import au.com.dius.pact.consumer.MessagePactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.junit5.ProviderType;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.annotations.PactDirectory;
import au.com.dius.pact.core.model.messaging.Message;
import au.com.dius.pact.core.model.messaging.MessagePact;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import pt.psoft.g1.psoftg1.configuration.SecurityConfig;
import pt.psoft.g1.psoftg1.external.service.AuthServiceClient;
import pt.psoft.g1.psoftg1.usermanagement.model.Reader;
import pt.psoft.g1.psoftg1.usermanagement.repositories.UserRepository;
import pt.psoft.g1.psoftg1.usermanagement.services.UserService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What the library reads from the tokens of the users service: the account id in the subject, and the roles.
 * It is a message contract because the token reaches the library through the client, not through a call between them.
 */
@ExtendWith(PactConsumerTestExt.class)
@PactDirectory("../contracts")
@PactTestFor(providerName = "users-tokens", providerType = ProviderType.ASYNCH, pactVersion = PactSpecVersion.V3)
class TokenContractIntegrationTest {

    @Pact(consumer = "library")
    MessagePact token(final MessagePactBuilder pact) {
        return pact.expectsToReceive("the claims of a reader's token")
                .withContent(new PactDslJsonBody().stringMatcher("sub", "\\d+,.+", "100,ana@mail.pt")
                        .stringValue("roles", "READER").stringType("email", "ana@mail.pt"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "token")
    void identifiesTheReaderAndTheRole(final List<Message> messages) throws Exception {
        final Map<String, Object> claims = new ObjectMapper()
                .readValue(messages.get(0).contentsAsBytes(), new TypeReference<>() { });
        final Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").claims(c -> c.putAll(claims)).build();
        final Reader ana = Reader.newReader("ana@mail.pt", "Ana Silva");
        final UserRepository repository = mock(UserRepository.class);
        when(repository.findByAuthId(100L)).thenReturn(Optional.of(ana));

        final var authentication = new SecurityConfig().jwtAuthenticationConverter().convert(jwt);

        assertEquals(List.of("ROLE_READER"),
                authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList());
        assertSame(ana, new UserService(repository, mock(AuthServiceClient.class)).getAuthenticatedUser(authentication));
    }
}
