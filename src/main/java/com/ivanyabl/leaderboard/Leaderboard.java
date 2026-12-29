package com.ivanyabl.leaderboard;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
class Leaderboard {
    private static final int PAGE_SIZE = 20;
    private static final int RADIUS = 5;
    private final JdbcClient db;

    Leaderboard(JdbcClient db) {
        this.db = db;
    }

    record Entry(long rank, UUID runId, String nickname, long result, Instant finishedAt) {}
    record Page(int page, int size, boolean hasNext, List<Entry> entries) {}
    record Neighbours(long rank, List<Entry> entries) {}

    // Only the enum supplies SQL fragments. UUID breaks exact ties at database timestamp precision.
    private String order(Game game) {
        return "ORDER BY result " + game.order().name() + ", finished_at, id";
    }

    private String ranked(Game game, boolean week) {
        return """
                SELECT row_number() OVER (%s) AS rank,
                       id, player_id, result, finished_at
                FROM runs WHERE game = :game AND status = 'FINISHED'
                """.formatted(order(game))
                + (week ? " AND finished_at >= statement_timestamp() - interval '168 hours'" : "");
    }

    Page page(Game game, String period, int page) {
        boolean week = switch (period) {
            case "all" -> false;
            case "week" -> true;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use period=all or week");
        };
        if (page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Negative page");
        List<Entry> rows = entries(game, week, (long) page * PAGE_SIZE, PAGE_SIZE + 1);
        boolean hasNext = rows.size() > PAGE_SIZE;
        return new Page(page, PAGE_SIZE, hasNext, hasNext ? rows.subList(0, PAGE_SIZE) : rows);
    }

    long rank(Game game, UUID id) {
        return db.sql("SELECT rank FROM (" + ranked(game, false) + ") ranked WHERE id = :id")
                .param("game", game.name()).param("id", id).query(Long.class).single();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Neighbours neighbours(UUID id) {
        Game game = db.sql("SELECT game FROM runs WHERE id = ? AND status = 'FINISHED'")
                .param(id).query(String.class).optional().map(Game::valueOf)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ranked run not found"));
        long rank = rank(game, id);
        long above = Math.min(RADIUS, rank - 1);
        return new Neighbours(rank, entries(game, false, rank - above - 1, above + 1 + RADIUS));
    }

    private List<Entry> entries(Game game, boolean week, long offset, long limit) {
        String sql = """
                SELECT r.rank, r.id, p.nickname, r.result, r.finished_at
                FROM (%s %s LIMIT :limit OFFSET :offset) r
                JOIN players p ON p.id = r.player_id
                ORDER BY r.rank
                """.formatted(ranked(game, week), order(game));
        return db.sql(sql).param("game", game.name()).param("limit", limit).param("offset", offset)
                .query((rs, i) -> new Entry(rs.getLong("rank"), rs.getObject("id", UUID.class),
                        rs.getString("nickname"), rs.getLong("result"), rs.getTimestamp("finished_at").toInstant()))
                .list();
    }
}
