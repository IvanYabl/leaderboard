package com.ivanyabl.leaderboard;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
class Players {
    private static final Pattern BEARER = Pattern.compile("(?i:Bearer) ([A-Za-z0-9_-]{43})");
    private final SecureRandom random = new SecureRandom();
    private final JdbcClient db;

    Players(JdbcClient db) {
        this.db = db;
    }

    record Registration(UUID playerId, String token) {}

    Registration register(String nickname) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        UUID id = db.sql("INSERT INTO players (nickname, token_hash) VALUES (?, ?) RETURNING id")
                .params(nickname.strip(), hash(token)).query(UUID.class).single();
        return new Registration(id, token);
    }

    UUID authenticate(String authorization) {
        // Hold the player until the run transaction commits, including during concurrent deletion.
        return db.sql("SELECT id FROM players WHERE token_hash = ? FOR KEY SHARE")
                .param(tokenHash(authorization)).query(UUID.class).optional()
                .orElseThrow(Players::unauthorized);
    }

    void delete(String authorization) {
        if (db.sql("DELETE FROM players WHERE token_hash = ?").param(tokenHash(authorization)).update() == 0) {
            throw unauthorized();
        }
    }

    private static byte[] tokenHash(String authorization) {
        if (authorization == null) throw unauthorized();
        var match = BEARER.matcher(authorization);
        if (!match.matches()) throw unauthorized();
        return hash(match.group(1));
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Valid bearer token required");
    }
}
