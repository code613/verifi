package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import com.verifi.portal.identity.PortalRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("local")
@ConditionalOnProperty(name = "verifi.sandbox.enabled", havingValue = "true")
@Transactional(readOnly = true)
public class SimulationService {
    public record Order(UUID orderId, String applicantName, String packageName, Instant submittedAt, Instant completedAt) {}
    public record Report(UUID orderId, Instant completedAt, String result, String description) {}

    private static final String ORDERS = """
            select o.id, o.applicant_name, o.package_name, s.submitted_at, s.completed_at
            from screening_orders o
            left join local_provider_simulations s on s.organization_id = o.organization_id and s.order_id = o.id
            where o.organization_id = ? and o.status = 'QUEUED'
            """;
    private final JdbcTemplate jdbc;

    public SimulationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Order> orders(CurrentActor actor) {
        requireAdmin(actor);
        return jdbc.query(ORDERS + " order by o.created_at desc, o.id desc", this::order, actor.organizationId());
    }

    @Transactional
    public Order submit(CurrentActor actor, UUID orderId) {
        lockOrder(actor, orderId);
        jdbc.update("""
                insert into local_provider_simulations(organization_id, order_id, submitted_by)
                values (?, ?, ?) on conflict (organization_id, order_id) do nothing
                """, actor.organizationId(), orderId, actor.id());
        return findOrder(actor, orderId);
    }

    @Transactional
    public Order complete(CurrentActor actor, UUID orderId) {
        lockOrder(actor, orderId);
        Order existing = findOrder(actor, orderId);
        if (existing.submittedAt() == null) {
            throw new ScreeningException(409, "SIMULATION_NOT_STARTED", "Simulate submission before completing the fixture.");
        }
        if (existing.completedAt() == null) {
            jdbc.update("""
                    update local_provider_simulations
                    set completed_at = greatest(submitted_at, clock_timestamp()), completed_by = ?
                    where organization_id = ? and order_id = ?
                    """, actor.id(), actor.organizationId(), orderId);
            return findOrder(actor, orderId);
        }
        return existing;
    }

    public Report report(CurrentActor actor, UUID orderId) {
        requireAdmin(actor);
        Order existing = findOrder(actor, orderId);
        if (existing.completedAt() == null) {
            throw new ScreeningException(409, "SIMULATION_INCOMPLETE", "Complete the simulation to open its sample report.");
        }
        return new Report(existing.orderId(), existing.completedAt(), "Fixture completed",
                "The local simulator returned this fixed sample. No external search or applicant assessment took place.");
    }

    private static void requireAdmin(CurrentActor actor) {
        if (actor.role() != PortalRole.CLIENT_ADMIN) {
            throw new ScreeningException(403, "FORBIDDEN", "Only a local client administrator can access the provider simulation.");
        }
    }

    private void lockOrder(CurrentActor actor, UUID orderId) {
        requireAdmin(actor);
        var ids = jdbc.queryForList("""
                select id from screening_orders where organization_id = ? and id = ? and status = 'QUEUED' for update
                """, UUID.class, actor.organizationId(), orderId);
        if (ids.isEmpty()) throw ScreeningException.missing();
    }

    private Order findOrder(CurrentActor actor, UUID orderId) {
        return jdbc.query(ORDERS + " and o.id = ?", this::order, actor.organizationId(), orderId)
                .stream().findFirst().orElseThrow(ScreeningException::missing);
    }

    private Order order(ResultSet row, int rowNumber) throws SQLException {
        var submitted = row.getTimestamp("submitted_at");
        var completed = row.getTimestamp("completed_at");
        return new Order(row.getObject("id", UUID.class), row.getString("applicant_name"), row.getString("package_name"),
                submitted == null ? null : submitted.toInstant(), completed == null ? null : completed.toInstant());
    }
}
