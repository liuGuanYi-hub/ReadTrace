package com.readtrace.server.auth;

public record AuthContext(long userId, long sessionId, String email) {
    public static final String REQUEST_ATTR = "readtrace.auth.context";
}
