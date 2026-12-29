package com.ivanyabl.leaderboard;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class ApiController {
    private final Players players;
    private final Runs runs;
    private final Leaderboard leaderboard;

    ApiController(Players players, Runs runs, Leaderboard leaderboard) {
        this.players = players;
        this.runs = runs;
        this.leaderboard = leaderboard;
    }

    record Register(@NotBlank @Size(max = 24) @Pattern(regexp = "[\\p{L}\\p{M}\\p{N}_. -]+") String nickname) {}
    record Start(@NotNull Game game, @Pattern(regexp = "[a-zA-Z0-9._+-]{1,64}") String gameVersion) {}
    record Score(@NotNull Long result) {}

    @PostMapping("/players")
    ResponseEntity<Players.Registration> register(@Valid @RequestBody Register body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(players.register(body.nickname()));
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.CREATED)
    Runs.Started start(@RequestHeader(value = "Authorization", required = false) String auth,
                       @Valid @RequestBody Start body) {
        return runs.start(auth, body.game(), body.gameVersion());
    }

    @PostMapping("/runs/{id}/finish")
    ResponseEntity<Runs.Finish> finish(@RequestHeader(value = "Authorization", required = false) String auth,
                                       @PathVariable UUID id, @Valid @RequestBody Score body) {
        var finish = runs.finish(auth, id, body.result());
        return ResponseEntity.status(finish.reason() == null ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_ENTITY)
                .body(finish);
    }

    @GetMapping("/games/{game}/leaderboard")
    Leaderboard.Page page(@PathVariable String game, @RequestParam(defaultValue = "all") String period,
                          @RequestParam(defaultValue = "0") int page) {
        return leaderboard.page(Game.parse(game), period, page);
    }

    @GetMapping("/runs/{id}/neighbours")
    Leaderboard.Neighbours neighbours(@PathVariable UUID id) {
        return leaderboard.neighbours(id);
    }

    @DeleteMapping("/players/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@RequestHeader(value = "Authorization", required = false) String auth) {
        players.delete(auth);
    }
}
