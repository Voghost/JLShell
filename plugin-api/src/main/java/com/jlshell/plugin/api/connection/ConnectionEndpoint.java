package com.jlshell.plugin.api.connection;

import java.util.Objects;

/** A saved plugin connection has no access to credentials, SSH settings or another provider's data. */
public record ConnectionEndpoint(String kind, String target, int port, String username) {
    public ConnectionEndpoint {
        Objects.requireNonNull(kind);
        target = Objects.requireNonNull(target).strip();
        username = Objects.requireNonNullElse(username, "").strip();
        if (target.isBlank() || port < 0 || port > 65535 || target.chars().anyMatch(Character::isISOControl)
                || username.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid connection endpoint");
        }
    }
}
