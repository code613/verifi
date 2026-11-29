package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("local")
@ConditionalOnProperty(name = "verifi.sandbox.enabled", havingValue = "true")
@RequestMapping("/api/sandbox/provider/orders")
public class SimulationController {
    private final SimulationService simulation;

    public SimulationController(SimulationService simulation) {
        this.simulation = simulation;
    }

    @GetMapping
    public List<SimulationService.Order> orders(@AuthenticationPrincipal CurrentActor actor) {
        return simulation.orders(actor);
    }

    @PostMapping("/{orderId}/submit")
    public SimulationService.Order submit(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID orderId) {
        return simulation.submit(actor, orderId);
    }

    @PostMapping("/{orderId}/complete")
    public SimulationService.Order complete(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID orderId) {
        return simulation.complete(actor, orderId);
    }

    @GetMapping("/{orderId}/report")
    public SimulationService.Report report(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID orderId) {
        return simulation.report(actor, orderId);
    }
}
