package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import com.verifi.portal.identity.PortalRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@Profile("local")
@ConditionalOnProperty(name = "verifi.sandbox.enabled", havingValue = "true")
@Transactional(readOnly = true)
public class IntakeService {
    public record Invitation(UUID id, String email, Instant expiresAt, String status) {}
    public record IssuedInvitation(String token) {}
    public record Document(UUID id, ScreeningPurpose purpose, String reference, Instant createdAt) {}
    private record Recipient(UUID invitationId, UUID company, UUID issuer, String email) {}

    private final JdbcTemplate jdbc;
    private final ScreeningApplicantRepository applicants;
    private final SecureRandom random = new SecureRandom();
    private final byte[] sample;

    public IntakeService(JdbcTemplate jdbc, ScreeningApplicantRepository applicants) throws IOException {
        this.jdbc = jdbc;
        this.applicants = applicants;
        this.sample = new ClassPathResource("intake/sample-authorization.pdf").getContentAsByteArray();
    }

    private void requireAdmin(CurrentActor actor) {
        if (actor == null || actor.role() != PortalRole.CLIENT_ADMIN) {
            throw new ScreeningException(403, "FORBIDDEN", "Only sandbox client administrators can manage applicant intake.");
        }
    }

    public List<Invitation> invitations(CurrentActor actor) {
        requireAdmin(actor);
        return jdbc.query("""
                select id, email, expires_at,
                    case when applicant_id is not null then 'Completed' when revoked_at is not null then 'Revoked'
                         when expires_at <= now() then 'Expired' else 'Pending' end as status
                from sandbox_applicant_invitations where organization_id = ? order by created_at desc, id
                """, (rs, i) -> new Invitation(rs.getObject("id", UUID.class), rs.getString("email"),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("status")), actor.organizationId());
    }

    @Transactional
    public IssuedInvitation issue(CurrentActor actor, String recipient) {
        requireAdmin(actor);
        String email = recipient.trim().toLowerCase(Locale.ROOT);
        if (!email.endsWith("@example.invalid")) {
            throw new ScreeningException(422, "SYNTHETIC_EMAIL_REQUIRED", "Use a fictional @example.invalid email address.");
        }
        byte[] entropy = new byte[32];
        random.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        // Reissuing before completion replaces the previous link, including when the initial response was lost.
        int changed = jdbc.update("""
                insert into sandbox_applicant_invitations (id, organization_id, email, token_hash, issued_by, expires_at)
                values (?, ?, ?, ?, ?, now() + interval '24 hours')
                on conflict (organization_id, email) do update set token_hash = excluded.token_hash,
                  issued_by = excluded.issued_by, created_at = now(), revoked_at = null, expires_at = excluded.expires_at
                where sandbox_applicant_invitations.applicant_id is null
                """, UUID.randomUUID(), actor.organizationId(), email, hash(token), actor.id());
        if (changed == 0) {
            throw new ScreeningException(409, "INTAKE_COMPLETED", "This applicant has already completed the invitation.");
        }
        return new IssuedInvitation(token);
    }

    @Transactional
    public void revoke(CurrentActor actor, UUID id) {
        requireAdmin(actor);
        int matched = jdbc.update("""
                update sandbox_applicant_invitations set revoked_at = coalesce(revoked_at, now())
                where organization_id = ? and id = ? and applicant_id is null
                """, actor.organizationId(), id);
        if (matched == 0) {
            throw new ScreeningException(404, "INVITATION_UNAVAILABLE", "No open invitation was found.");
        }
    }

    @Transactional
    public void complete(String token, String firstName, String lastName) {
        // Keep token, issuer, recipient, and company bound on the server throughout redemption.
        var recipient = jdbc.query("""
                select i.id, i.organization_id, i.issued_by, i.email from sandbox_applicant_invitations i
                join portal_users u on u.id = i.issued_by and u.organization_id = i.organization_id
                where i.token_hash = ? and i.applicant_id is null and i.revoked_at is null and i.expires_at > now()
                    and u.enabled and u.role = 'CLIENT_ADMIN'
                for update of i
                """, (rs, i) -> new Recipient(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("issued_by", UUID.class), rs.getString("email")), hash(token)).stream().findFirst()
                .orElseThrow(() -> new ScreeningException(410, "INVITATION_UNAVAILABLE",
                        "This invitation is unavailable. Ask the administrator to check its status."));
        var applicant = applicants.saveAndFlush(new ScreeningApplicant(recipient.company(), recipient.issuer(),
                firstName.trim(), lastName.trim(), recipient.email()));
        jdbc.update("update sandbox_applicant_invitations set applicant_id = ? where id = ?", applicant.id, recipient.invitationId());
    }

    private static String hash(String token) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public byte[] sample(CurrentActor actor) {
        requireAdmin(actor);
        return sample.clone();
    }

    private void requireApplicant(CurrentActor actor, UUID applicantId) {
        requireAdmin(actor);
        applicants.findByIdAndOrganizationId(applicantId, actor.organizationId()).orElseThrow(ScreeningException::missing);
    }

    public List<Document> documents(CurrentActor actor, UUID applicantId, ScreeningPurpose purpose) {
        requireApplicant(actor, applicantId);
        return jdbc.query("""
                select id, purpose, created_at from sandbox_authorization_files
                where organization_id = ? and applicant_id = ? and purpose = ?
                """, (rs, i) -> document(rs), actor.organizationId(), applicantId, purpose.name());
    }

    @Transactional
    public Document upload(CurrentActor actor, UUID applicantId, ScreeningPurpose purpose, String contents) {
        requireApplicant(actor, applicantId);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(contents);
        } catch (IllegalArgumentException invalid) {
            throw invalidFile();
        }
        if (!Arrays.equals(bytes, sample)) throw invalidFile();
        // The sandbox admits exactly one fixture, so retrying the same upload returns the original reference.
        jdbc.update("""
                insert into sandbox_authorization_files(id, organization_id, applicant_id, purpose, uploaded_by, file_bytes)
                values (?, ?, ?, ?, ?, ?) on conflict (organization_id, applicant_id, purpose) do nothing
                """, UUID.randomUUID(), actor.organizationId(), applicantId, purpose.name(), actor.id(), bytes);
        return documents(actor, applicantId, purpose).getFirst();
    }

    public byte[] download(CurrentActor actor, UUID id) {
        requireAdmin(actor);
        return jdbc.query("select file_bytes from sandbox_authorization_files where organization_id = ? and id = ?",
                (rs, i) -> rs.getBytes(1), actor.organizationId(), id).stream().findFirst().orElseThrow(ScreeningException::missing);
    }

    private static Document document(ResultSet rs) throws SQLException {
        var id = rs.getObject("id", UUID.class);
        return new Document(id, ScreeningPurpose.valueOf(rs.getString("purpose")), "SAMPLE-" + id,
                rs.getTimestamp("created_at").toInstant());
    }

    private static ScreeningException invalidFile() {
        return new ScreeningException(422, "SAMPLE_FILE_REQUIRED", "Upload the unmodified sample authorization PDF provided here.");
    }
}
