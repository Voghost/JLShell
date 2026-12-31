package com.jlshell.plugin.api.connection;

import java.util.Objects;

/**
 * Localized metadata for a non-SSH connection. The host scopes the stable id to
 * the contributing program plugin. Zero hides the port, username is optional.
 * All fields are plain text. Only non-secret targets may be requested.
 */
public record ConnectionKind(String id, String label, String targetLabel, String placeholder,
                             int defaultPort, boolean username, String help) {
    public ConnectionKind {
        if (id == null || !id.matches("[a-z][a-z0-9_-]{0,47}")) {
            throw new IllegalArgumentException("Invalid connection kind");
        }
        if (label == null || label.isBlank() || targetLabel == null || targetLabel.isBlank()
                || defaultPort < 0 || defaultPort > 65535) {
            throw new IllegalArgumentException("Missing label or invalid port");
        }
        placeholder = Objects.requireNonNullElse(placeholder, "");
        help = Objects.requireNonNullElse(help, "");
    }
}
