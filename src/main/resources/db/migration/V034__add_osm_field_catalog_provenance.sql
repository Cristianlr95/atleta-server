-- Additive catalog metadata; existing fields and their IDs/owners are preserved.
-- Unknown provenance remains NULL. OSM imports are not availability/booking data.
ALTER TABLE field_locations ADD COLUMN osm_type VARCHAR(8);
ALTER TABLE field_locations ADD COLUMN osm_id BIGINT;
ALTER TABLE field_locations ADD COLUMN osm_source_date DATE;
ALTER TABLE field_locations ADD COLUMN osm_access VARCHAR(16);

ALTER TABLE field_locations ADD CONSTRAINT uk_field_locations_osm UNIQUE (osm_type, osm_id);
ALTER TABLE field_locations ADD CONSTRAINT ck_field_locations_osm_provenance CHECK (
    (osm_type IS NULL AND osm_id IS NULL AND osm_source_date IS NULL AND osm_access IS NULL)
    OR
    (osm_type IS NOT NULL AND osm_type IN ('node', 'way', 'relation')
      AND osm_id IS NOT NULL AND osm_id > 0
      AND osm_source_date IS NOT NULL
      AND osm_access IS NOT NULL AND osm_access IN ('PUBLIC', 'PERMISSIVE', 'CUSTOMERS', 'UNKNOWN')
      AND creator_uuid IS NULL)
);

CREATE INDEX idx_field_locations_active_order ON field_locations(activo, ciudad, nombre, id);
CREATE INDEX idx_field_locations_active_coordinates ON field_locations(activo, latitud, longitud);
