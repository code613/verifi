package com.verifi.portal.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class SandboxMemberAccess {
    private final PortalUserRepository users;
    private final boolean sandboxEnabled;

    public SandboxMemberAccess(PortalUserRepository users, Environment environment) {
        this.users = users;
        this.sandboxEnabled = environment.acceptsProfiles(Profiles.of("local"))
                && environment.getProperty("verifi.sandbox.enabled", Boolean.class, false);
    }

    boolean enabled() { return sandboxEnabled; }

    boolean permitsLogin(PortalUser user) {
        return user.sandboxGeneration() == null || sandboxEnabled;
    }

    /** Revoke all sessions from before a sandbox member was disabled, even after re-enabling. */
    public OncePerRequestFilter sessionFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (authentication != null && authentication.getPrincipal() instanceof CurrentActor actor
                        && actor.sandboxGeneration() != null
                        && (!sandboxEnabled || !users.existsByIdAndEnabledTrueAndSandboxGeneration(
                                actor.id(), actor.sandboxGeneration()))) {
                    new SecurityContextLogoutHandler().logout(request, response, authentication);
                }
                chain.doFilter(request, response);
            }
        };
    }
}
