package com.ivanyabl.leaderboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:tc:postgresql:16-alpine:///leaderboard}",
        "spring.datasource.username=${TEST_DB_USER:test}",
        "spring.datasource.password=${TEST_DB_PASSWORD:test}",
        "spring.datasource.hikari.schema=leaderboard_test",
        "spring.flyway.default-schema=leaderboard_test",
        "leaderboard.checkout-min-ms=10000",
        "leaderboard.allowed-origins=http://localhost:5173"
})
@AutoConfigureMockMvc
class ApiTest {
    private static final String API = "/api/v1";
    private static final String BOARD = API + "/games/platformulation/leaderboard";
    private static final String RUNS = API + "/runs";
    private static final String ME = API + "/players/me";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    private String auth;

    @BeforeEach
    void reset() throws Exception {
        db.sql("DELETE FROM leaderboard_test.players").update();
        auth = register("Иван");
    }

    @Test
    void accessIsBoundToHashedTokenAndOwner() throws Exception {
        byte[] stored = db.sql("SELECT token_hash FROM players").query(byte[].class).single();
        assertThat(stored).isEqualTo(MessageDigest.getInstance("SHA-256")
                .digest(auth.substring(7).getBytes(StandardCharsets.US_ASCII)));
        mvc.perform(post(RUNS).contentType(APPLICATION_JSON).content("{\"game\":\"platformulation\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete(ME).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        UUID run = start("PLATFORMULATION");
        finish(run, register("Second"), 0).andExpect(status().isNotFound());
        mvc.perform(get(RUNS + "/" + run + "/neighbours")).andExpect(status().isNotFound());
        finish(run, auth, 0).andExpect(status().isOk()).andExpect(jsonPath("$.rank").value(1));
        finish(run, auth, 7).andExpect(status().isConflict());
        mvc.perform(get(BOARD)).andExpect(jsonPath("$.entries[0].nickname").value("Иван"))
                .andExpect(jsonPath("$.entries[0].result").value(0))
                .andExpect(jsonPath("$.entries[0].token").doesNotExist());
    }

    @Test
    void invalidInputNeverClosesARun() throws Exception {
        for (String nickname : new String[]{"  ", "<script>", "a".repeat(25)}) {
            mvc.perform(post(API + "/players").contentType(APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("nickname", nickname))))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(RUNS).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"game\":\"unknown\"}")).andExpect(status().isBadRequest());
        UUID run = start("platformulation");
        for (String result : new String[]{"null", "0.5", "\"0\"", "true", "9223372036854775808"}) {
            mvc.perform(post(RUNS + "/" + run + "/finish").header("Authorization", auth)
                    .contentType(APPLICATION_JSON).content("{\"result\":" + result + "}"))
                    .andExpect(status().isBadRequest());
        }
        finish(run, auth, 0).andExpect(status().isOk());
        mvc.perform(get(BOARD + "?period=month")).andExpect(status().isBadRequest());
        mvc.perform(get(BOARD + "?page=-1")).andExpect(status().isBadRequest());
        mvc.perform(get(API + "/games/bad/leaderboard")).andExpect(status().isBadRequest());
    }

    @Test
    void rejectionIsPersistedAndCannotBeRetriedOrRanked() throws Exception {
        UUID id = start("platformulation");
        finish(id, auth, 99999).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.reason").value("TOO_MANY_LEVELS"));
        finish(id, auth, 0).andExpect(status().isConflict());
        finish(start("the-last-checkout"), auth, 1).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.reason").value("TIME_TOO_SHORT"));
        finish(start("the-last-checkout"), auth, 500000).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.reason").value("TIME_EXCEEDS_RUN"));
        assertThat(db.sql("SELECT count(*) FROM runs WHERE status='REJECTED' AND finished_at IS NOT NULL")
                .query(Integer.class).single()).isEqualTo(3);
        mvc.perform(get(BOARD)).andExpect(jsonPath("$.entries").isEmpty());
        mvc.perform(get(RUNS + "/" + id + "/neighbours")).andExpect(status().isNotFound());
    }

    @Test
    void bothDirectionsAndFirstFinishWinsTies() throws Exception {
        score("platformulation", 5, 1);
        UUID first = score("platformulation", 8, 1);
        score("platformulation", 8, 2);
        score("THE_LAST_CHECKOUT", 33000, 1);
        UUID fastest = score("the-last-checkout", 15000, 1);
        score("the-last-checkout", 15000, 2);
        mvc.perform(get(BOARD)).andExpect(jsonPath("$.entries", hasSize(3)))
                .andExpect(jsonPath("$.entries[0].runId").value(first.toString()))
                .andExpect(jsonPath("$.entries[2].result").value(5));
        mvc.perform(get(API + "/games/the-last-checkout/leaderboard"))
                .andExpect(jsonPath("$.entries", hasSize(3)))
                .andExpect(jsonPath("$.entries[0].runId").value(fastest.toString()))
                .andExpect(jsonPath("$.entries[2].result").value(33000));
    }

    @Test
    void versionIsStoredAndExactTiesUseUuidOrder() throws Exception {
        var response = mvc.perform(post(RUNS).header("Authorization", auth).contentType(APPLICATION_JSON)
                        .content("""
                                {"game":"platformulation","gameVersion":"1.0.1-web"}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse();
        UUID id = UUID.fromString(json.readTree(response.getContentAsByteArray()).get("runId").asText());
        assertThat(db.sql("SELECT game_version FROM runs WHERE id = ?").param(id).query(String.class).single())
                .isEqualTo("1.0.1-web");
        finish(id, auth, 0).andExpect(status().isOk());
        UUID other = start("platformulation");
        finish(other, auth, 0).andExpect(status().isOk());
        db.sql("UPDATE runs SET finished_at = statement_timestamp()").update();
        var sorted = List.of(id.toString(), other.toString()).stream().sorted().toList();
        mvc.perform(get(BOARD)).andExpect(jsonPath("$.entries[0].runId").value(sorted.getFirst()))
                .andExpect(jsonPath("$.entries[1].runId").value(sorted.getLast()));
    }

    @Test
    void weekUsesFinishTimeAndRestartsNumbering() throws Exception {
        UUID old = score("platformulation", 42, 1);
        db.sql("UPDATE runs SET started_at = now() - interval '9 days', finished_at = now() - interval '8 days' WHERE id=?")
                .param(old).update();
        UUID recent = score("platformulation", 5, 2);
        db.sql("UPDATE runs SET started_at = now() - interval '9 days' WHERE id=?").param(recent).update();
        mvc.perform(get(BOARD + "?period=week&page=0"))
                .andExpect(jsonPath("$.entries", hasSize(1)))
                .andExpect(jsonPath("$.entries[0].rank").value(1))
                .andExpect(jsonPath("$.entries[0].result").value(5));
        mvc.perform(get(BOARD + "?period=all")).andExpect(jsonPath("$.entries", hasSize(2)));
    }

    @Test
    void paginationAndNeighboursKeepAbsoluteRanksAcrossPageBoundary() throws Exception {
        UUID[] ids = new UUID[26];
        for (int i = 0; i < ids.length; i++) ids[i] = score("platformulation", 26 - i, i + 1);
        mvc.perform(get(BOARD)).andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.entries", hasSize(20)));
        mvc.perform(get(BOARD + "?page=1")).andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.entries[0].rank").value(21))
                .andExpect(jsonPath("$.entries", hasSize(6)));
        mvc.perform(get(RUNS + "/" + ids[19] + "/neighbours"))
                .andExpect(jsonPath("$.rank").value(20)).andExpect(jsonPath("$.entries", hasSize(11)))
                .andExpect(jsonPath("$.entries[0].rank").value(15))
                .andExpect(jsonPath("$.entries[5].runId").value(ids[19].toString()))
                .andExpect(jsonPath("$.entries[10].rank").value(25));
        for (int i : new int[]{0, 25}) {
            mvc.perform(get(RUNS + "/" + ids[i] + "/neighbours"))
                    .andExpect(jsonPath("$.entries", hasSize(6)));
        }
    }

    @Test
    void deletingPlayerRevokesTokenAndCascadesAllStatuses() throws Exception {
        score("platformulation", 3, 1);
        start("the-last-checkout");
        finish(start("platformulation"), auth, -1).andExpect(status().isUnprocessableEntity());
        mvc.perform(delete(ME).header("Authorization", auth)).andExpect(status().isNoContent());
        mvc.perform(delete(ME).header("Authorization", auth)).andExpect(status().isUnauthorized());
        assertThat(db.sql("SELECT count(*) FROM runs").query(Integer.class).single()).isZero();
        assertThat(db.sql("SELECT count(*) FROM players").query(Integer.class).single()).isZero();
    }

    @Test
    void simultaneousFinishCommitsOnlyOnce() throws Exception {
        UUID id = start("platformulation");
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> submit = () -> {
                gate.await();
                return finish(id, auth, 0).andReturn().getResponse().getStatus();
            };
            var first = pool.submit(submit);
            var second = pool.submit(submit);
            gate.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
    }

    @Test
    void browserPreflightAllowsConfiguredSiteOnly() throws Exception {
        mvc.perform(options(RUNS).header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
        mvc.perform(options(RUNS).header("Origin", "https://example.org")
                .header("Access-Control-Request-Method", "POST")).andExpect(status().isForbidden());
    }

    private String register(String nickname) throws Exception {
        JsonNode response = json.readTree(mvc.perform(post(API + "/players").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("nickname", nickname))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.playerId").isNotEmpty())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray());
        return "Bearer " + response.get("token").asText();
    }

    private UUID start(String game) throws Exception {
        var response = mvc.perform(post(RUNS).header("Authorization", auth).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("game", game))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).get("runId").asText());
    }

    private ResultActions finish(UUID id, String token, long result) throws Exception {
        return mvc.perform(post(RUNS + "/" + id + "/finish").header("Authorization", token)
                .contentType(APPLICATION_JSON).content("{\"result\":" + result + "}"));
    }

    private UUID score(String game, long result, int rank) throws Exception {
        UUID id = start(game);
        db.sql("UPDATE runs SET started_at = now() - interval '2 minutes' WHERE id = ?").param(id).update();
        finish(id, auth, result).andExpect(status().isOk()).andExpect(jsonPath("$.rank").value(rank));
        return id;
    }
}
