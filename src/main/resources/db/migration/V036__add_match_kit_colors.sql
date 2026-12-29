-- Preserve historical matches: null is unknown; no backfill or default.
ALTER TABLE matches ADD COLUMN home_kit_color VARCHAR(8);
ALTER TABLE matches ADD COLUMN away_kit_color VARCHAR(8);
ALTER TABLE matches ADD CONSTRAINT ck_match_kit_colors CHECK (
    (home_kit_color IS NULL AND away_kit_color IS NULL)
    OR (
        home_kit_color IS NOT NULL AND away_kit_color IS NOT NULL
        AND home_kit_color IN ('Azul','Rojo','Blanco','Negro','Verde','Amarillo','Naranjo','Morado')
        AND away_kit_color IN ('Azul','Rojo','Blanco','Negro','Verde','Amarillo','Naranjo','Morado')
        AND home_kit_color <> away_kit_color
    )
);
