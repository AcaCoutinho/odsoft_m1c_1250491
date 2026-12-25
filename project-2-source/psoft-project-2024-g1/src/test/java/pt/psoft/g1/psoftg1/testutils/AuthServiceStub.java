package pt.psoft.g1.psoftg1.testutils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.converter.RsaKeyConverters;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-process stub of lms-authnusers with the endpoints the library calls. It signs tokens with the key pair of the
 * real service, so the library validates them as in production.
 */
public final class AuthServiceStub {
    private static final class Account {
        private String username;
        private String password;
        private String fullName;
        private final String role;

        private Account(String username, String password, String fullName, String role) {
            this.username = username;
            this.password = password;
            this.fullName = fullName;
            this.role = role;
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    // The id is the index + 100, so it never matches the ids of the library's own table by accident
    private static final int FIRST_ID = 100;
    private static final List<Account> ACCOUNTS = new CopyOnWriteArrayList<>(List.of(
            new Account("maria@gmail.com", "Mariaroberta!123", "Maria Roberta", "LIBRARIAN"),
            new Account("manuel@gmail.com", "Manuelino123!", "Manuel Sarapinto das Coives", "READER"),
            new Account("antonio@gmail.com", "Antoniocosta!123", "António Costa", "READER")));
    private static final HttpServer SERVER = start();

    private AuthServiceStub() {
    }

    public static class Initializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            TestPropertyValues.of("auth.service.url=" + url()).applyTo(context);
        }
    }

    public static String url() {
        return "http://localhost:" + SERVER.getAddress().getPort();
    }

    public static String login(String username, String password) {
        final Account account = find(username);
        if (account == null || !account.password.equals(password)) {
            throw new AssertionError("Login rejected: " + username);
        }
        try {
            final var claims = new JWTClaimsSet.Builder()
                    .subject((ACCOUNTS.indexOf(account) + FIRST_ID) + "," + username)
                    .claim("roles", account.role)
                    .expirationTime(Date.from(Instant.now().plusSeconds(3600)))
                    .build();
            final var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(RsaKeyConverters.pkcs8()
                    .convert(new ClassPathResource("rsa.private.key").getInputStream())));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Account find(String username) {
        return ACCOUNTS.stream().filter(a -> a.username.equals(username)).findFirst().orElse(null);
    }

    private static HttpServer start() {
        try {
            final HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/public/register", AuthServiceStub::register);
            server.createContext("/api/users/me", AuthServiceStub::ownAccount);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void register(HttpExchange exchange) throws IOException {
        final JsonNode request = JSON.readTree(exchange.getRequestBody());
        final String username = request.get("username").asText();
        if (find(username) != null) {
            respond(exchange, 409, Map.of("message", "Conflict"));
        } else if (request.get("password").asText().length() < 8) {
            respond(exchange, 400, Map.of("message", "Bad Request", "details", List.of("Given Password is not valid")));
        } else {
            ACCOUNTS.add(new Account(username, request.get("password").asText(), request.get("name").asText(),
                    request.get("role").asText()));
            respond(exchange, 200, view(ACCOUNTS.get(ACCOUNTS.size() - 1)));
        }
    }

    private static void ownAccount(HttpExchange exchange) throws IOException {
        final Account account;
        try {
            final String token = exchange.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
            final String subject = SignedJWT.parse(token).getJWTClaimsSet().getSubject();
            account = ACCOUNTS.get(Integer.parseInt(subject.split(",")[0]) - FIRST_ID);
        } catch (Exception e) {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer");
            respond(exchange, 401, Map.of());
            return;
        }
        if (exchange.getRequestMethod().equals("PATCH")) {
            final JsonNode request = JSON.readTree(exchange.getRequestBody());
            account.username = request.path("username").asText(account.username);
            account.password = request.path("password").asText(account.password);
            account.fullName = request.path("fullName").asText(account.fullName);
        }
        respond(exchange, 200, view(account));
    }

    private static Map<String, String> view(Account account) {
        return Map.of("id", String.valueOf(ACCOUNTS.indexOf(account) + FIRST_ID), "username", account.username,
                "fullName", account.fullName);
    }

    private static void respond(HttpExchange exchange, int status, Object body) throws IOException {
        final byte[] json = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, json.length);
        exchange.getResponseBody().write(json);
        exchange.close();
    }
}
