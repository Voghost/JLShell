package com.jlshell.core.model;

/**
 * 连接类型。
 */
public enum ConnectionType {
    SSH,
    TELNET,
    RSH,
    SERIAL,
    LOCAL_SHELL,
    WSL,
    EXTENSION;

    /** Zero means that the built-in profile does not specify a network port. */
    public int defaultPort() {
        return switch (this) {
            case SSH -> 22;
            case TELNET -> 23;
            case RSH -> 514;
            default -> 0;
        };
    }
}
