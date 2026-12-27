package pt.psoft.g1.psoftg1.featuremanagement.system;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;
import pt.psoft.g1.psoftg1.testutils.AuthServiceStub;

import static pt.psoft.g1.psoftg1.testutils.ApiTestClient.*;

/**
 * System (end-to-end) test of the release of a feature, only through the public HTTP API: each state of the flag, seen by a
 * beta user and by another reader.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:system-test")
@ActiveProfiles("bootstrap")
@ContextConfiguration(initializers = AuthServiceStub.Initializer.class)
class FeatureApiSystemTest {
    private static final String OTHER_READER = "antonio@gmail.com";
    private static final String OTHER_READER_PASSWORD = "Antoniocosta!123";
    private static final String BOOK = "9789720706386";

    @Autowired
    private WebTestClient client;

    private StatusAssertions change(String token, String feature, String body) {
        return client.put().uri("/api/features/{name}", feature)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus();
    }

    private StatusAssertions related(String token) {
        return client.get().uri("/api/books/{isbn}/related", BOOK)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus();
    }

    // The other system tests use the same database
    @AfterEach
    void turnOff() {
        change(login(LIBRARIAN, LIBRARIAN_PASSWORD), "related-books", "{\"state\":\"OFF\",\"betaUsers\":[]}").isOk();
    }

    @Test
    void eachStateHasItsAudience() {
        final String librarian = login(LIBRARIAN, LIBRARIAN_PASSWORD);
        final String betaUser = login(READER, READER_PASSWORD);
        final String otherReader = login(OTHER_READER, OTHER_READER_PASSWORD);

        related(betaUser).isNotFound();

        change(librarian, "related-books", "{\"state\":\"DARK\",\"betaUsers\":[\"" + READER + "\"]}").isOk();
        related(betaUser).isNotFound();
        related(otherReader).isNotFound();

        change(librarian, "related-books", "{\"state\":\"BETA\"}").isOk()
                .expectBody()
                .jsonPath("$.betaUsers[0]").isEqualTo(READER)
                .jsonPath("$.modifiedAt").isNotEmpty();
        related(betaUser).isOk().expectBody().jsonPath("$.items").isNotEmpty();
        related(otherReader).isNotFound();

        change(librarian, "related-books", "{\"state\":\"ON\"}").isOk();
        related(otherReader).isOk();

        change(librarian, "related-books", "{\"state\":\"OFF\"}").isOk();
        related(betaUser).isNotFound();
        related(otherReader).isNotFound();
    }

    @Test
    void onlyLibrariansChangeOrSeeTheState() {
        final String reader = login(READER, READER_PASSWORD);

        change(reader, "related-books", "{\"state\":\"ON\"}").isForbidden();
        client.get().uri("/api/features/related-books").headers(h -> h.setBearerAuth(reader))
                .exchange().expectStatus().isForbidden();
        client.get().uri("/api/features/related-books").exchange().expectStatus().isUnauthorized();
        related(reader).isNotFound();
    }

    @Test
    void invalidChangesAreRejected() {
        final String librarian = login(LIBRARIAN, LIBRARIAN_PASSWORD);

        change(librarian, "unknown", "{\"state\":\"ON\"}").isNotFound();
        change(librarian, "related-books", "{\"state\":\"MAYBE\"}").isBadRequest();
        change(librarian, "related-books", "{}").isBadRequest();
        change(librarian, "related-books", "{\"state\":\"BETA\",\"betaUsers\":[\" \"]}").isBadRequest();
    }

    @Test
    void thePublicDocumentationDoesNotShowTheFeature() {
        client.get().uri("/api-docs").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.paths['/api/books/{isbn}/related']").doesNotExist();
    }
}
