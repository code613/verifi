package com.verifi.portal.screening;

import com.verifi.portal.identity.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/intake")
@Profile("local")
@ConditionalOnProperty(name = "verifi.sandbox.enabled", havingValue = "true")
public class IntakeController {
    public record Invite(@NotBlank @Email @Size(max = 254) String email) {}
    public record Complete(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                           @NotBlank @Size(max = 100) String firstName, @NotBlank @Size(max = 100) String lastName) {}
    public record Upload(@NotNull UUID applicantId, @NotNull ScreeningPurpose purpose,
                         @NotBlank @Size(max = 8192) String contents) {}
    private final IntakeService service;

    public IntakeController(IntakeService service) { this.service = service; }

    @GetMapping("/invitations")
    public List<IntakeService.Invitation> list(@AuthenticationPrincipal CurrentActor actor) {
        return service.invitations(actor);
    }

    @PostMapping("/invitations")
    public IntakeService.IssuedInvitation issue(@AuthenticationPrincipal CurrentActor actor, @Valid @RequestBody Invite input) {
        return service.issue(actor, input.email());
    }

    @PostMapping("/invitations/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id) {
        service.revoke(actor, id);
    }

    @PostMapping("/public/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void complete(@Valid @RequestBody Complete input) {
        service.complete(input.token(), input.firstName(), input.lastName());
    }

    @GetMapping("/documents")
    public List<IntakeService.Document> documents(@AuthenticationPrincipal CurrentActor actor, @RequestParam UUID applicantId,
            @RequestParam ScreeningPurpose purpose) {
        return service.documents(actor, applicantId, purpose);
    }

    @PostMapping("/documents")
    public IntakeService.Document upload(@AuthenticationPrincipal CurrentActor actor, @Valid @RequestBody Upload input) {
        return service.upload(actor, input.applicantId(), input.purpose(), input.contents());
    }

    @GetMapping("/sample")
    public ResponseEntity<byte[]> sample(@AuthenticationPrincipal CurrentActor actor) {
        return pdf(service.sample(actor));
    }

    @GetMapping("/documents/{id}/file")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal CurrentActor actor, @PathVariable UUID id) {
        return pdf(service.download(actor, id));
    }

    private ResponseEntity<byte[]> pdf(byte[] contents) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sample-authorization.pdf\"").body(contents);
    }
}
