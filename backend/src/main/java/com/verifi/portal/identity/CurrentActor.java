package com.verifi.portal.identity;

import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

/** Immutable, credential-free identity stored in the authenticated session. */
public record CurrentActor(UUID id, String email, String displayName,
                           UUID organizationId, PortalRole role, Long sandboxGeneration) implements Principal, Serializable {
    public CurrentActor(UUID id, String email, String displayName, UUID organizationId, PortalRole role) {
        this(id, email, displayName, organizationId, role, null);
    }

    @Override
    public String getName() {
        return id.toString();
    }
}
