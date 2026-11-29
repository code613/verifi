package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import com.verifi.portal.identity.PortalRole;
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

import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"verifi.sandbox.enabled=true", "VERIFI_DEMO_ENABLED=false"})
@ActiveProfiles("local")
@Testcontainers
class IntakeIntegrationTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired IntakeService intake;
    @Autowired ScreeningService screening;
    @Autowired JdbcTemplate jdbc;

    CurrentActor admin;
    CurrentActor other;
    CurrentActor member;

    @BeforeEach
    void setup() {
        admin = identity(UUID.randomUUID(), PortalRole.CLIENT_ADMIN);
        other = identity(UUID.randomUUID(), PortalRole.CLIENT_ADMIN);
        member = identity(admin.organizationId(), PortalRole.MEMBER);
    }

    private CurrentActor identity(UUID org, PortalRole role) {
        UUID id = UUID.randomUUID();
        String email = id + "@example.invalid";
        jdbc.update("insert into organizations(id,name) values (?, 'Synthetic company') on conflict do nothing", org);
        jdbc.update("""
                insert into portal_users(id, organization_id, email, display_name, role, password_hash)
                values (?, ?, ?, 'Synthetic tester', ?, 'unused-test-hash')
                """, id, org, email, role.name());
        return new CurrentActor(id, email, "Synthetic tester", org, role);
    }

    @Test
    void issuingAndRevokingReplaceUnredeemedLinksAndRejectForeignAccess() {
        denied("FORBIDDEN", () -> intake.issue(member, "test@example.invalid"));
        denied("SYNTHETIC_EMAIL_REQUIRED", () -> intake.issue(admin, "test@real.test"));
        var first = intake.issue(admin, "test@example.invalid");
        var invite = intake.invitations(admin).getFirst();
        assertThat(intake.invitations(other)).isEmpty();
        assertThat(jdbc.queryForObject("select token_hash from sandbox_applicant_invitations where id = ?", String.class,
                invite.id())).hasSize(64).isNotEqualTo(first.token());
        denied("INVITATION_UNAVAILABLE", () -> intake.revoke(other, invite.id()));
        var replaced = intake.issue(admin, invite.email());
        denied("INVITATION_UNAVAILABLE", () -> intake.complete(first.token(), "Sample", "Tester"));
        intake.revoke(admin, invite.id());
        denied("INVITATION_UNAVAILABLE", () -> intake.complete(replaced.token(), "Sample", "Tester"));
        assertThat(intake.invitations(admin).getFirst().status()).isEqualTo("Revoked");

        var reopened = intake.issue(admin, invite.email());
        assertThat(intake.invitations(admin)).singleElement().satisfies(row -> assertThat(row.status()).isEqualTo("Pending"));
        intake.complete(reopened.token(), "Sample", "Tester");
        assertThat(intake.invitations(admin).getFirst().status()).isEqualTo("Completed");
        denied("INTAKE_COMPLETED", () -> intake.issue(admin, invite.email()));
        assertThat(screening.applicants(admin)).singleElement().satisfies(person -> {
            assertThat(person.firstName()).isEqualTo("Sample");
            assertThat(person.email()).isEqualTo(invite.email());
        });
        assertThat(screening.applicants(other)).isEmpty();
    }

    @Test
    void expiredInvitationsCannotCreateApplicants() {
        var issued = intake.issue(admin, "expired@example.invalid");
        jdbc.update("""
                update sandbox_applicant_invitations set created_at = now() - interval '2 days',
                  expires_at = now() - interval '1 day' where organization_id = ?
                """, admin.organizationId());
        assertThat(intake.invitations(admin).getFirst().status()).isEqualTo("Expired");
        denied("INVITATION_UNAVAILABLE", () -> intake.complete(issued.token(), "Sample", "Expired"));
        assertThat(screening.applicants(admin)).isEmpty();
    }

    @Test
    void exactlyOneConcurrentRedemptionCreatesAnApplicant() throws Exception {
        var issued = intake.issue(admin, "race@example.invalid");
        var start = new CountDownLatch(1);
        Callable<String> redeem = () -> {
            start.await();
            try {
                intake.complete(issued.token(), "Synthetic", "Applicant");
                return "saved";
            } catch (ScreeningException unavailable) {
                return unavailable.code;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(redeem);
            var second = pool.submit(redeem);
            start.countDown();
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("saved", "INVITATION_UNAVAILABLE");
        }
        assertThat(screening.applicants(admin)).hasSize(1);
    }

    @Test
    void documentUploadsAreFixtureOnlyAndBoundToCompanyApplicantAndPurpose() {
        var applicant = screening.createApplicant(admin,
                new ScreeningDtos.CreateApplicant("Synthetic", "Applicant", "sample@example.invalid"));
        var purpose = ScreeningPurpose.EMPLOYMENT;
        var bytes = intake.sample(admin);
        var contents = Base64.getEncoder().encodeToString(bytes);
        denied("FORBIDDEN", () -> intake.sample(member));
        denied("FORBIDDEN", () -> intake.upload(member, applicant.id(), purpose, contents));
        denied("RESOURCE_NOT_FOUND", () -> intake.upload(other, applicant.id(), purpose, contents));
        denied("SAMPLE_FILE_REQUIRED", () -> intake.upload(admin, applicant.id(), purpose, "abcd"));
        assertThat(intake.documents(admin, applicant.id(), purpose)).isEmpty();
        var saved = intake.upload(admin, applicant.id(), purpose, contents);
        assertThat(intake.upload(admin, applicant.id(), purpose, contents)).isEqualTo(saved);
        assertThat(intake.documents(admin, applicant.id(), purpose)).containsExactly(saved);
        assertThat(intake.documents(admin, applicant.id(), ScreeningPurpose.TENANT)).isEmpty();
        assertThat(intake.download(admin, saved.id())).isEqualTo(bytes);
        denied("RESOURCE_NOT_FOUND", () -> intake.download(other, saved.id()));
        denied("FORBIDDEN", () -> intake.download(member, saved.id()));
        assertThat(screening.consents(admin, applicant.id())).isEmpty();
    }

    private void denied(String code, ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ScreeningException.class,
                failure -> assertThat(failure.code).isEqualTo(code));
    }
}
