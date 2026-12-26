package com.krikbuzz.live.auth;

import java.util.UUID;

public record UserPrincipal(
        UUID id,
        String email,
        String name,
        Role role
) {
}
