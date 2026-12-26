-- One history entry per match, rating and calculation mode.
-- Normal and rotative entries may coexist for the same rating.
-- Existing duplicates must be investigated before migration; no data is deleted.
ALTER TABLE rating_history
    ADD CONSTRAINT uq_rating_history_match_rating_mode
    UNIQUE (match_id, player_rating_id, rotative_goalkeeper_mode);
