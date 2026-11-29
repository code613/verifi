package com.verifi.portal.screening;

import static org.assertj.core.api.Assertions.assertThat;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"verifi.sandbox.enabled=true", "VERIFI_DEMO_ENABLED=false"})
@ActiveProfiles("local")
@Testcontainers
class CompanyAdminIntegrationTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;
    final String demoPassword = UUID.randomUUID().toString();
    static final String USERS = "/api/company-admin/users";
    static final String PACKAGES = "/api/company-admin/packages";
    Client admin;
    Client other;

    @BeforeEach void provisionCompanies() throws Exception {
        admin = createAdministrator();
        other = createAdministrator();
    }

    @Test void memberAccessAndSessionRevocationAreEnforcedAcrossCompanies() throws Exception {
        String email = "fixture-" + UUID.randomUUID() + "@example.invalid";
        String name = "Fictional member";
        Map<String, String> input = Map.of("email", email, "password", demoPassword, "displayName", name);
        assertThat(admin.post(USERS, Map.of("email", "staff@example.com", "password", demoPassword, "displayName", name))
                .statusCode()).isEqualTo(400);
        assertThat(admin.post(USERS, Map.of("email", email, "password", "界".repeat(25), "displayName", name))
                .statusCode()).isEqualTo(422);
        var created = admin.post(USERS, input);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).doesNotContain(demoPassword, "passwordHash");
        assertThat(json.readTree(created.body()).get("role").asText()).isEqualTo("MEMBER");
        String statusPath = USERS + "/" + json.readTree(created.body()).get("id").asText() + "/status";
        assertThat(other.get(USERS).body()).doesNotContain(email);
        assertThat(other.post(statusPath, Map.of("enabled", false)).statusCode()).isEqualTo(404);
        assertThat(admin.post(USERS, input).statusCode()).isEqualTo(409);
        var adminId = json.readTree(admin.get("/api/session").body()).get("user").get("id").asText();
        assertThat(admin.post(USERS + "/" + adminId + "/status", Map.of("enabled", false)).statusCode()).isEqualTo(404);

        var member = new Client();
        assertThat(member.login(email).statusCode()).isEqualTo(204);
        assertThat(member.get("/api/orders").statusCode()).isEqualTo(200);
        assertThat(member.get(USERS).statusCode()).isEqualTo(403);
        assertThat(member.get(PACKAGES).statusCode()).isEqualTo(403);
        assertThat(member.post(statusPath, Map.of("enabled", true)).statusCode()).isEqualTo(403);
        assertThat(admin.post(statusPath, Map.of("enabled", false)).statusCode()).isEqualTo(204);
        assertThat(new Client().login(email).statusCode()).isEqualTo(401);
        assertThat(admin.post(statusPath, Map.of("enabled", true)).statusCode()).isEqualTo(204);
        assertThat(member.get("/api/orders").statusCode()).isEqualTo(401);
        assertThat(member.login(email).statusCode()).isEqualTo(204);
        assertThat(member.get("/api/orders").statusCode()).isEqualTo(200);
    }

    @Test void packageChangesAffectOnlyOwnWizardAndPreserveAssignmentIdentity() throws Exception {
        var id = LocalScreeningSeed.TENANT_PACKAGE;
        jdbc.update("""
                INSERT INTO screening_packages(id,name,description,purpose) VALUES (?, 'Tenant demo', 'Fixture', 'TENANT')
                ON CONFLICT (id) DO NOTHING
                """, id);
        var otherPackage = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO screening_packages(id,name,description,purpose) VALUES (?, 'Other catalog', 'Fixture', 'TENANT')
                """, otherPackage);
        assertThat(admin.get(PACKAGES).body()).contains(id.toString()).doesNotContain(otherPackage.toString());
        assertThat(admin.post(PACKAGES + "/" + otherPackage + "/assignment", Map.of("assigned", true)).statusCode())
                .isEqualTo(404);
        String endpoint = PACKAGES + "/" + id + "/assignment";
        assertThat(admin.post(endpoint, Map.of("assigned", true)).statusCode()).isEqualTo(204);
        JsonNode original = json.readTree(admin.get("/api/packages").body()).get(0);
        assertThat(original.get("packageId").asText()).isEqualTo(id.toString());
        assertThat(json.readTree(other.get("/api/packages").body()).size()).isZero();
        assertThat(admin.post(endpoint, Map.of("assigned", false)).statusCode()).isEqualTo(204);
        assertThat(json.readTree(admin.get("/api/packages").body()).size()).isZero();
        assertThat(admin.post(endpoint, Map.of("assigned", true)).statusCode()).isEqualTo(204);
        assertThat(json.readTree(admin.get("/api/packages").body()).get(0)).isEqualTo(original);
    }

    private Client createAdministrator() throws Exception {
        UUID company = UUID.randomUUID(), id = UUID.randomUUID();
        String email = id + "@example.invalid";
        jdbc.update("INSERT INTO organizations(id,name) VALUES (?, 'Synthetic company')", company);
        jdbc.update("""
                INSERT INTO portal_users(id, organization_id, email, display_name, role, password_hash)
                VALUES (?, ?, ?, 'Fixture admin', 'CLIENT_ADMIN', ?)
                """, id, company, email, passwords.encode(demoPassword));
        var client = new Client();
        assertThat(client.login(email).statusCode()).isEqualTo(204);
        return client;
    }

    private class Client {
        final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();

        HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, Map<String, ?> body) throws Exception {
            String token = json.readTree(get("/api/session").body()).get("csrfToken").asText();
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json").header("X-CSRF-TOKEN", token)
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> login(String email) throws Exception {
            return post("/api/session/login", Map.of("email", email, "password", demoPassword));
        }
    }
}
