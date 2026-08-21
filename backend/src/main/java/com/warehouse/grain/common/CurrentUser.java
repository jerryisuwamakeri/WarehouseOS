package com.warehouse.grain.common;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Resolves the acting username for ledger entries and inspection records. */
public final class CurrentUser {

    private static final String SYSTEM = "system";

    private CurrentUser() {
    }

    /** The authenticated username, or {@code "system"} for scheduled work. */
    public static String username() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            return SYSTEM;
        }
        return authentication.getName();
    }
}
