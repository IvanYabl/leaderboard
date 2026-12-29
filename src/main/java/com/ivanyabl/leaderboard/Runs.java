package com.ivanyabl.leaderboard;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;

@Service
class Runs {
    private final JdbcClient db;
    private final Players players;
    private final ResultPolicy policy;
    private final Leaderboard leaderboard;

    Runs(JdbcClient db, Players players, ResultPolicy policy, Leaderboard leaderboard) {
        this.db = db;
        this.players = players;
        this.policy = policy;
        this.leaderboard = leaderboard;
    }

    record Started(UUID runId) {}
    record Finish(String status, Long rank, ResultPolicy.Rejection reason) {}
    private record Run(Game game, String status, Timestamp startedAt) {}

    @Transactional
    public Started start(String auth, Game game, String version) {
        UUID playerId = players.authenticate(auth);
        UUID id = db.sql("""
                        INSERT INTO runs (player_id, game, game_version)
                        VALUES (:player, :game, :version) RETURNING id
                        """)
                .param("player", playerId).param("game", game.name()).param("version", version)
                .query(UUID.class).single();
        return new Started(id);
    }

    @Transactional
    public Finish finish(String auth, UUID id, long result) {
        UUID playerId = players.authenticate(auth);
        Run run = db.sql("""
                        SELECT game, status, started_at FROM runs
                        WHERE id = ? AND player_id = ? FOR UPDATE
                        """)
                .params(id, playerId)
                .query((rs, i) -> new Run(Game.valueOf(rs.getString("game")),
                        rs.getString("status"), rs.getTimestamp("started_at")))
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (!run.status().equals("STARTED")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Run already closed");
        }

        Timestamp now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single();
        long elapsedMs = Duration.between(run.startedAt().toInstant(), now.toInstant()).toMillis();
        var reason = policy.rejection(run.game(), result, elapsedMs);
        String status = reason == null ? "FINISHED" : "REJECTED";
        db.sql("UPDATE runs SET status = ?, result = ?, finished_at = ? WHERE id = ?")
                .params(status, result, now, id).update();

        // Return normally on rejection so the terminal state is committed.
        Long rank = reason == null ? leaderboard.rank(run.game(), id) : null;
        return new Finish(status, rank, reason);
    }
}
