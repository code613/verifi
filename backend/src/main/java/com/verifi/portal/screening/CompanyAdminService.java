package com.verifi.portal.screening;

import com.verifi.portal.screening.CompanyAdminController.CreateMember;
import com.verifi.portal.screening.CompanyAdminController.MemberView;
import com.verifi.portal.screening.CompanyAdminController.PackageView;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local")
@ConditionalOnProperty(name = "verifi.sandbox.enabled", havingValue = "true")
@Transactional(readOnly = true)
public class CompanyAdminService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;

    public CompanyAdminService(JdbcTemplate jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    public List<MemberView> members(UUID company) {
        return jdbc.query("""
                SELECT id, display_name, email, role, enabled, sandbox_generation IS NOT NULL AS managed
                  FROM portal_users WHERE organization_id = ? ORDER BY lower(display_name), email
                """, (row, n) -> new MemberView(row.getObject("id", UUID.class), row.getString("display_name"),
                row.getString("email"), row.getString("role"), row.getBoolean("enabled"), row.getBoolean("managed")),
                company);
    }

    @Transactional
    public MemberView createMember(UUID company, CreateMember request) {
        int length = request.password().getBytes(StandardCharsets.UTF_8).length;
        if (length < 12 || length > 72) {
            throw new ScreeningException(422, "PASSWORD_LENGTH", "Use a demo password of 12 to 72 UTF-8 bytes.");
        }
        UUID id = UUID.randomUUID();
        String email = request.email().toLowerCase(Locale.ROOT);
        String name = request.displayName().strip();
        int added = jdbc.update("""
                INSERT INTO portal_users(id, organization_id, email, display_name, role, password_hash, sandbox_generation)
                VALUES (?, ?, ?, ?, 'MEMBER', ?, 1) ON CONFLICT (email) DO NOTHING
                """, id, company, email, name, passwords.encode(request.password()));
        if (added == 0) {
            throw new ScreeningException(409, "EMAIL_UNAVAILABLE", "Choose another demo email address.");
        }
        return new MemberView(id, name, email, "MEMBER", true, true);
    }

    @Transactional
    public void setMemberStatus(UUID company, UUID memberId, boolean enabled) {
        int count = jdbc.update("""
                UPDATE portal_users SET enabled = ?, sandbox_generation = sandbox_generation +
                    CASE WHEN enabled <> ? THEN 1 ELSE 0 END
                 WHERE id = ? AND organization_id = ? AND role = 'MEMBER' AND sandbox_generation IS NOT NULL
                """, enabled, enabled, memberId, company);
        if (count == 0) throw ScreeningException.missing();
    }

    public List<PackageView> packages(UUID company) {
        return jdbc.query("""
                SELECT p.id, p.name, p.purpose, coalesce(a.active, false) AS assigned
                  FROM screening_packages p LEFT JOIN organization_screening_packages a
                    ON a.package_id = p.id AND a.organization_id = ?
                 WHERE p.active AND p.id IN (?, ?) ORDER BY p.name, p.id
                """, (row, n) -> new PackageView(row.getObject("id", UUID.class), row.getString("name"),
                row.getString("purpose"), row.getBoolean("assigned")),
                company, LocalScreeningSeed.EMPLOYMENT_PACKAGE, LocalScreeningSeed.TENANT_PACKAGE);
    }

    @Transactional
    public void setPackageAssignment(UUID company, UUID packageId, boolean assigned) {
        if (!LocalScreeningSeed.EMPLOYMENT_PACKAGE.equals(packageId) && !LocalScreeningSeed.TENANT_PACKAGE.equals(packageId)) {
            throw ScreeningException.missing();
        }
        // Match the lock used by order submission. Keep the row ID so historical orders stay linked.
        jdbc.queryForObject("SELECT id FROM organizations WHERE id = ? FOR UPDATE", UUID.class, company);
        int count = jdbc.update("""
                INSERT INTO organization_screening_packages(id, organization_id, package_id, active)
                SELECT ?, ?, id, ? FROM screening_packages WHERE id = ? AND active
                ON CONFLICT (organization_id, package_id) DO UPDATE SET active = EXCLUDED.active
                """, UUID.randomUUID(), company, assigned, packageId);
        if (count == 0) throw ScreeningException.missing();
    }
}
