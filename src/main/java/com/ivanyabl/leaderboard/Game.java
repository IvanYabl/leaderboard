package com.ivanyabl.leaderboard;

import com.fasterxml.jackson.annotation.JsonCreator;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

public enum Game {
    PLATFORMULATION(Sort.Direction.DESC),
    THE_LAST_CHECKOUT(Sort.Direction.ASC);

    private final Sort.Direction order;

    Game(Sort.Direction order) {
        this.order = order;
    }

    public Sort.Direction order() {
        return order;
    }

    @JsonCreator
    public static Game parse(String value) {
        try {
            return valueOf(value.replace('-', '_').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown game");
        }
    }
}
