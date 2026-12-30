package com.aig.fileprocessor.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthenticatedOwnerTest {
    private final AuthenticatedOwner authenticatedOwner = new AuthenticatedOwner();

    @Test
    void usesTheOidcSubjectAsTheStableOwnerId() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("cognito-keycloak-subject")
                .issuedAt(Instant.now())
                .build();

        assertEquals("cognito-keycloak-subject", authenticatedOwner.ownerId(jwt));
    }

    @Test
    void rejectsTokensWithoutASubject() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .issuedAt(Instant.now())
                .build();

        assertThrows(IllegalArgumentException.class, () -> authenticatedOwner.ownerId(jwt));
    }
}
