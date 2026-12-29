#!/usr/bin/env python3
"""Validate an OSM CSV and emit a staged, opt-in PostgreSQL import.
This script does not connect to a database. The generated SQL rolls back by default.
"""
import argparse
from collections import Counter
import csv
from datetime import date
from decimal import Decimal, InvalidOperation
import json
from pathlib import Path
import sys

HEADER = ('osm_type', 'osm_id', 'nombre', 'direccion', 'ciudad',
          'latitud', 'longitud', 'acceso', 'fecha_fuente')
ACCESS = {'': 'UNKNOWN', 'unknown': 'UNKNOWN', 'public': 'PUBLIC',
          'yes': 'PUBLIC', 'permissive': 'PERMISSIVE', 'customers': 'CUSTOMERS'}

PREAMBLE = r"""\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '120s';
CREATE TEMP TABLE field_catalog_stage (
    osm_type VARCHAR(8) NOT NULL,
    osm_id BIGINT NOT NULL,
    nombre TEXT NOT NULL,
    direccion TEXT NOT NULL,
    ciudad TEXT NOT NULL,
    latitud NUMERIC(10,8) NOT NULL,
    longitud NUMERIC(11,8) NOT NULL,
    osm_access VARCHAR(16) NOT NULL,
    fecha_fuente DATE NOT NULL,
    exclusion TEXT NOT NULL
) ON COMMIT DROP;
COPY field_catalog_stage FROM STDIN WITH (FORMAT csv);
"""
PROMOTION = r"""\.
-- Lock for this explicit transaction to avoid a race with a newly created user field.
LOCK TABLE field_locations IN SHARE ROW EXCLUSIVE MODE;

SELECT CASE WHEN exclusion = '' THEN 'ELIGIBLE' ELSE exclusion END AS staged_status, COUNT(*) AS rows
FROM field_catalog_stage GROUP BY 1 ORDER BY 1;

CREATE TEMP TABLE field_catalog_candidates ON COMMIT DROP AS
WITH identity_rank AS (
    SELECT s.*, ROW_NUMBER() OVER (PARTITION BY osm_type, osm_id
                  ORDER BY fecha_fuente DESC, nombre, ciudad, direccion, latitud, longitud, osm_access) AS identity_rank
    FROM field_catalog_stage s WHERE exclusion = ''
), normalized AS (
    SELECT *,
       translate(lower(regexp_replace(trim(nombre), '[[:space:]]+', ' ', 'g')), 'áéíóúüñ', 'aeiouun') AS name_key,
       translate(lower(regexp_replace(trim(ciudad), '[[:space:]]+', ' ', 'g')), 'áéíóúüñ', 'aeiouun') AS city_key
    FROM identity_rank WHERE identity_rank = 1
), name_rank AS (
    SELECT n.*, ROW_NUMBER() OVER (PARTITION BY name_key, city_key
        ORDER BY CASE osm_type WHEN 'relation' THEN 0 WHEN 'way' THEN 1 ELSE 2 END, osm_id) AS name_rank
    FROM normalized n
)
SELECT * FROM name_rank WHERE name_rank = 1;

-- Conservative: a name+commune collision requires manual review, never overwrite
-- a legacy or user-created field, attach a new OSM ID to it, or rename it silently.
CREATE TEMP TABLE field_catalog_new ON COMMIT DROP AS
SELECT s.* FROM field_catalog_candidates s WHERE NOT EXISTS (
    SELECT 1 FROM field_locations f WHERE
      (f.osm_type = s.osm_type AND f.osm_id = s.osm_id)
      OR (translate(lower(regexp_replace(trim(f.nombre), '[[:space:]]+', ' ', 'g')), 'áéíóúüñ', 'aeiouun') = s.name_key
          AND translate(lower(regexp_replace(trim(f.ciudad), '[[:space:]]+', ' ', 'g')), 'áéíóúüñ', 'aeiouun') = s.city_key)
);

SELECT
    (SELECT COUNT(*) FROM field_catalog_stage WHERE exclusion = '') AS eligible_rows,
    (SELECT COUNT(*) FROM field_catalog_candidates) AS unique_candidates,
    (SELECT COUNT(*) FROM field_catalog_new) AS new_rows,
    (SELECT COUNT(*) FROM field_catalog_candidates) - (SELECT COUNT(*) FROM field_catalog_new) AS existing_or_colliding_rows;

WITH inserted AS (
    INSERT INTO field_locations (
        nombre, direccion, ciudad, latitud, longitud, activo, creator_uuid,
        osm_type, osm_id, osm_source_date, osm_access, created_at, updated_at, version
    )
    SELECT nombre, CASE WHEN direccion = '' THEN 'Dirección no informada' ELSE direccion END,
           ciudad, latitud, longitud, TRUE, NULL, osm_type, osm_id, fecha_fuente,
           osm_access, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
    FROM field_catalog_new
    ON CONFLICT DO NOTHING
    RETURNING id
)
SELECT COUNT(*) AS inserted_rows FROM inserted;
"""


def clean(value):
    # Single physical CSV line per record, including embedded newlines/tabs.
    return ' '.join(value.split())


def coordinate(value, bound):
    n = Decimal(value)
    if not n.is_finite() or not -bound <= n <= bound:
        raise ValueError('invalid-coordinate')
    return str(n.quantize(Decimal('0.00000001')))


def parse_row(row):
    if None in row or any(row.get(key) is None for key in HEADER):
        raise ValueError('invalid-columns')
    values = {key: clean(row[key]) for key in HEADER}
    if any(any(ord(c) < 32 or ord(c) == 127 for c in value) for value in values.values()):
        raise ValueError('control-characters')
    kind = values['osm_type'].lower()
    if kind not in ('node', 'way', 'relation'):
        raise ValueError('invalid-osm-type')
    try:
        osm_id = int(values['osm_id'])
    except ValueError:
        raise ValueError('invalid-osm-id') from None
    if not 0 < osm_id <= 9223372036854775807:
        raise ValueError('invalid-osm-id')
    try:
        source_date = date.fromisoformat(values['fecha_fuente'])
        if source_date > date.today():
            raise ValueError()
    except ValueError:
        raise ValueError('invalid-source-date') from None
    try:
        lat = coordinate(values['latitud'], Decimal(90))
        lng = coordinate(values['longitud'], Decimal(180))
    except (InvalidOperation, ValueError):
        raise ValueError('invalid-coordinates') from None

    name, address, city = (values[key] for key in ('nombre', 'direccion', 'ciudad'))
    access = ACCESS.get(values['acceso'].lower())
    reason = ''
    if access is None:
        reason = 'RESTRICTED_OR_UNSUPPORTED_ACCESS'
    elif not name:
        reason = 'NAME_MISSING'
    elif not city:
        reason = 'COMMUNE_MISSING'
    elif len(name) > 150 or len(address) > 255 or len(city) > 120:
        reason = 'FIELD_TOO_LONG'

    return (kind, osm_id, name, address, city, lat, lng, access or 'UNKNOWN',
            source_date.isoformat(), reason)


def prepare(source, output, commit=False):
    counts = Counter()
    reader = csv.DictReader(source)
    if tuple(reader.fieldnames or ()) != HEADER:
        raise ValueError('El encabezado no coincide con el contrato CSV.')
    output.write('-- OSM data © OpenStreetMap contributors, ODbL 1.0\n')
    output.write('-- https://www.openstreetmap.org/copyright\n')
    output.write('-- Explicit import: apply only to an approved isolated catalog staging database.\n')
    output.write(PREAMBLE)
    writer = csv.writer(output, quoting=csv.QUOTE_ALL, lineterminator='\n')
    for row in reader:
        counts['source_rows'] += 1
        try:
            entry = parse_row(row)
        except ValueError as error:
            counts['invalid_rows'] += 1
            counts[str(error)] += 1
            continue
        writer.writerow(entry)
        counts['staged_rows'] += 1
        counts[entry[-1] or 'ELIGIBLE'] += 1
    output.write(PROMOTION)
    output.write('COMMIT;\n' if commit else 'ROLLBACK; -- ensayo, no persiste cambios\n')
    return dict(counts)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path, help='CSV OSM UTF-8')
    parser.add_argument('output', type=Path, help='SQL generado, sin conexión DB')
    parser.add_argument('--commit', action='store_true', help='Emitir COMMIT explícito; requiere aprobación aparte.')
    args = parser.parse_args()
    if args.source.resolve() == args.output.resolve():
        parser.error('El archivo de salida debe ser distinto al CSV.')
    # Exclusive creation to avoid overwriting any existing data or SQL.
    with args.source.open(encoding='utf-8-sig', newline='') as source, \
            args.output.open('x', encoding='utf-8', newline='') as output:
        counts = prepare(source, output, args.commit)
    print(json.dumps({'mode': 'commit' if args.commit else 'rollback',
                      'counts': counts}, ensure_ascii=False), file=sys.stderr)


if __name__ == '__main__':
    main()
