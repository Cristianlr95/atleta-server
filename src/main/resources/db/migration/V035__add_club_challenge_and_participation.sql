-- Additive: NULL means legacy/internal semantics; historical rows are untouched.
ALTER TABLE matches ADD COLUMN club_challenge_status VARCHAR(16);
ALTER TABLE matches ADD COLUMN home_lineup_ready BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE matches ADD COLUMN away_lineup_ready BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE matches ADD COLUMN home_participation_confirmed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE matches ADD COLUMN away_participation_confirmed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE matches ADD CONSTRAINT chk_club_challenge_status
    CHECK (club_challenge_status IN ('PENDING', 'ACCEPTED', 'DECLINED'));
ALTER TABLE matches ADD COLUMN home_result_confirmed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE matches ADD COLUMN away_result_confirmed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE match_players ADD COLUMN starter BOOLEAN;
ALTER TABLE match_players ADD COLUMN played BOOLEAN;
