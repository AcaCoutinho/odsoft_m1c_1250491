package pt.psoft.g1.psoftg1.external.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import pt.psoft.g1.psoftg1.exceptions.ConflictException;
import pt.psoft.g1.psoftg1.usermanagement.model.Role;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * REST client of the lms-authnusers service. Its errors become the exceptions this service already handles
 * (409, 400, 403); if it is down or fails, the caller gets 503.
 */
@Service
public class AuthServiceClient {
    private final RestClient client;

    public AuthServiceClient(final RestClient.Builder builder, @Value("${auth.service.url}") final String baseUrl) {
        final var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build());
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.client = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    public AuthAccount registerReader(final String username, final String password, final String fullName) {
        return call(() -> client.post().uri("/api/public/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(username, password, fullName, Role.READER))
                .retrieve().body(AuthAccount.class));
    }

    /** The account of the token's owner. */
    public AuthAccount getOwnAccount(final String token) {
        return call(() -> client.get().uri("/api/users/me")
                .headers(h -> h.setBearerAuth(token))
                .retrieve().body(AuthAccount.class));
    }

    /** Null fields are left unchanged. */
    public AuthAccount updateOwnAccount(final String token, final String username, final String password,
                                        final String fullName) {
        return call(() -> client.patch().uri("/api/users/me")
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateRequest(username, password, fullName))
                .retrieve().body(AuthAccount.class));
    }

    private static AuthAccount call(final Supplier<AuthAccount> request) {
        try {
            return request.get();
        } catch (final HttpClientErrorException.Conflict e) {
            throw new ConflictException("Username already exists!");
        } catch (final HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(details(e));
        } catch (final HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden
                       | HttpClientErrorException.NotFound e) {
            throw new AccessDeniedException("Account not accepted by the authentication service");
        } catch (final RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The authentication service is unavailable, try again later", e);
        }
    }

    // Error body of lms-authnusers: {"message": ..., "details": [...]}
    private static String details(final HttpClientErrorException e) {
        final JsonNode body = e.getResponseBodyAs(JsonNode.class);
        return body == null || !body.hasNonNull("details") ? "Invalid account data" : body.get("details").toString();
    }

    private record RegisterRequest(String username, String password, String name, String role) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record UpdateRequest(String username, String password, String fullName) {
    }
}
