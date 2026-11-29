package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import com.verifi.portal.identity.PortalRole;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static com.verifi.portal.screening.ScreeningDtos.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"verifi.sandbox.enabled=true", "VERIFI_DEMO_ENABLED=false"})
@ActiveProfiles("local")
@Testcontainers
class SimulationIntegrationTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired SimulationService simulation;
    @Autowired ScreeningService screening;
    @Autowired ScreeningPackageRepository packages;
    @Autowired PackageAssignmentRepository assignments;
    @Autowired JdbcTemplate jdbc;
    CurrentActor admin;
    UUID orderId;

    @BeforeEach
    void queueFictionalOrder() {
        admin = administrator();
        var applicant = screening.createApplicant(admin,
                new CreateApplicant("Fictional", "Example", "person@example.invalid"));
        var catalog = packages.saveAndFlush(new ScreeningPackage(UUID.randomUUID(),
                "Test fixture", "Fictional assignment", ScreeningPurpose.TENANT));
        var assigned = assignments.saveAndFlush(new PackageAssignment(admin.organizationId(), catalog.id));
        var consent = screening.recordConsent(admin, applicant.id(), new CreateConsent(UUID.randomUUID(),
                ScreeningPurpose.TENANT, "fixture-ref", true, screening.consentPolicy().version())).value();
        orderId = screening.createOrder(admin, new CreateOrder(UUID.randomUUID(), applicant.id(), assigned.id, consent.id())).value().id();
    }

    @Test
    void localTransitionsAndRetriesPreserveOneLedgerEntryAndTheRealQueue() {
        assertThat(simulation.orders(admin)).singleElement().satisfies(row -> assertThat(row.submittedAt()).isNull());
        expectStatus(409, () -> simulation.complete(admin, orderId));
        expectStatus(409, () -> simulation.report(admin, orderId));

        var started = simulation.submit(admin, orderId);
        assertThat(started.submittedAt()).isNotNull();
        assertThat(started.completedAt()).isNull();
        expectStatus(409, () -> simulation.report(admin, orderId));

        var finished = simulation.complete(admin, orderId);
        assertThat(finished.submittedAt()).isEqualTo(started.submittedAt());
        assertThat(finished.completedAt()).isAfterOrEqualTo(started.submittedAt());
        assertThat(simulation.submit(admin, orderId)).isEqualTo(finished);
        assertThat(simulation.complete(admin, orderId)).isEqualTo(finished);
        assertThat(simulation.orders(admin)).containsExactly(finished);
        assertThat(simulation.report(admin, orderId).result()).isEqualTo("Fixture completed");
        assertThat(screening.order(admin, orderId).status()).isEqualTo("QUEUED");
    }

    @Test
    void hidesOtherCompaniesAndDeniesMemberReadsAndWrites() {
        var other = administrator();
        var member = new CurrentActor(UUID.randomUUID(), "member@example.invalid", "Member", admin.organizationId(), PortalRole.MEMBER);
        expectStatus(403, () -> simulation.orders(member));
        expectStatus(403, () -> simulation.submit(member, orderId));
        expectStatus(403, () -> simulation.complete(member, orderId));
        expectStatus(403, () -> simulation.report(member, orderId));
        simulation.submit(admin, orderId);
        simulation.complete(admin, orderId);
        assertThat(simulation.orders(other)).isEmpty();
        expectStatus(404, () -> simulation.submit(other, orderId));
        expectStatus(404, () -> simulation.complete(other, orderId));
        expectStatus(404, () -> simulation.report(other, orderId));
    }

    @Test
    void concurrentSubmissionsShareOneSimulatedEntry() throws Exception {
        try (var workers = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = workers.submit(() -> { start.await(); return simulation.submit(admin, orderId); });
            var second = workers.submit(() -> { start.await(); return simulation.submit(admin, orderId); });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
            assertThat(simulation.orders(admin)).hasSize(1);
        }
    }

    private CurrentActor administrator() {
        var organizationId = UUID.randomUUID();
        var id = UUID.randomUUID();
        String email = id + "@example.invalid";
        jdbc.update("insert into organizations(id,name) values (?,?)", organizationId, "Fictional Company");
        jdbc.update("""
                insert into portal_users(id, organization_id, email, display_name, role, password_hash)
                values (?, ?, ?, 'Fixture admin', 'CLIENT_ADMIN', 'unused-test-hash')
                """, id, organizationId, email);
        return new CurrentActor(id, email, "Fixture admin", organizationId, PortalRole.CLIENT_ADMIN);
    }

    private void expectStatus(int expected, ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ScreeningException.class,
                failure -> assertThat(failure.status).isEqualTo(expected));
    }
}
