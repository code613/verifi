package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("local")
@ConditionalOnProperty(name = "verifi.sandbox.enabled", havingValue = "true")
@RequestMapping("/api/company-admin")
@PreAuthorize("hasRole('CLIENT_ADMIN')")
public class CompanyAdminController {
    private final CompanyAdminService service;

    public CompanyAdminController(CompanyAdminService service) {
        this.service = service;
    }

    public record MemberView(UUID id, String displayName, String email, String role, boolean enabled, boolean managed) {}
    public record PackageView(UUID id, String name, String purpose, boolean assigned) {}
    public record CreateMember(@NotBlank @Size(max = 120) String displayName,
            @NotBlank @Email @Size(max = 254) @Pattern(regexp = "(?i)[a-z0-9][a-z0-9._+%-]*@example\\.invalid") String email,
            @NotBlank @Size(max = 72) String password) {
        @Override public String toString() { return "CreateMember[redacted]"; }
    }
    public record MemberStatus(@NotNull Boolean enabled) {}
    public record PackageStatus(@NotNull Boolean assigned) {}

    @GetMapping("/users")
    public List<MemberView> members(@AuthenticationPrincipal CurrentActor actor) {
        return service.members(actor.organizationId());
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public MemberView createMember(@AuthenticationPrincipal CurrentActor actor, @Valid @RequestBody CreateMember member) {
        return service.createMember(actor.organizationId(), member);
    }

    @PostMapping("/users/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setMemberStatus(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                                @Valid @RequestBody MemberStatus status) {
        service.setMemberStatus(actor.organizationId(), id, status.enabled());
    }

    @GetMapping("/packages")
    public List<PackageView> packages(@AuthenticationPrincipal CurrentActor actor) {
        return service.packages(actor.organizationId());
    }

    @PostMapping("/packages/{id}/assignment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setPackageAssignment(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id,
                                     @Valid @RequestBody PackageStatus status) {
        service.setPackageAssignment(actor.organizationId(), id, status.assigned());
    }
}
