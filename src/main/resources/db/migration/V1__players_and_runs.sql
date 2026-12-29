CREATE TABLE players (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    nickname varchar(24) NOT NULL CHECK (btrim(nickname) <> ''),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    player_id uuid NOT NULL REFERENCES players(id) ON DELETE CASCADE,
    game varchar(32) NOT NULL CHECK (game IN ('PLATFORMULATION', 'THE_LAST_CHECKOUT')),
    status varchar(8) NOT NULL DEFAULT 'STARTED' CHECK (status IN ('STARTED', 'FINISHED', 'REJECTED')),
    result bigint,
    game_version varchar(64),
    started_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    finished_at timestamptz,
    CHECK (
        (status = 'STARTED' AND result IS NULL AND finished_at IS NULL) OR
        (status <> 'STARTED' AND result IS NOT NULL AND finished_at IS NOT NULL)
    ),
    CHECK (status <> 'FINISHED' OR
        CASE game WHEN 'PLATFORMULATION' THEN result >= 0 ELSE result > 0 END)
);

CREATE INDEX runs_player_idx ON runs (player_id);
CREATE INDEX runs_desc_idx ON runs (game, result DESC, finished_at, id) WHERE status = 'FINISHED';
CREATE INDEX runs_asc_idx ON runs (game, result ASC, finished_at, id) WHERE status = 'FINISHED';
CREATE INDEX runs_week_idx ON runs (game, finished_at) WHERE status = 'FINISHED';
