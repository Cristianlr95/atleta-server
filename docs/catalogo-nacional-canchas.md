# Catálogo nacional de canchas (candidato QA)

## Alcance

El catálogo incorpora un origen público de ubicaciones de fútbol (OpenStreetMap) sin
reemplazar ni editar las canchas que ya creó la comunidad. Una cancha listada no
se considera verificada en terreno: **no informa una reserva, tarifa, aforo,
horario ni disponibilidad en tiempo real**. Un valor OSM de acceso público,
permitido o clientes describe lo que indica la fuente, no un permiso confirmado
por ATLETA. La disponibilidad siempre es `UNKNOWN`.

Los datos derivados de OSM conservan el identificador completo
`node|way|relation/id`, URL de origen, fecha de la fuente y clasificación
conservadora de acceso. Atribución: © OpenStreetMap contributors, [ODbL 1.0](https://www.openstreetmap.org/copyright).
Antes de distribución pública, conservar atribución y las condiciones ODbL de la
base de datos derivada; distribuir/poner a disposición los datos derivados según
corresponda. Fuente de extracción nacional: [Geofabrik Chile](https://download.geofabrik.de/south-america/chile/).
La atribución se muestra incluso en la lista sin mapa.

## Cambio de API

| Ruta | Comportamiento |
|---|---|
| GET /api/v1/fields | Compatibilidad original: devuelve registros propios/legados, excluidos los importados OSM para no cargar un catálogo entero en clientes antiguos. |
| GET /api/v1/fields/search?q=concepcion&page=0&size=20 | Búsqueda literal por nombre, dirección y comuna, insensible a mayúsculas y acentos. `ciudad` opcional filtra comuna exacta normalizada. Retorna `items,page,size,hasMore`. Página 0–1000, tamaño 1–50; activos por defecto. |
| GET /api/v1/fields/{id} | Recupera por identificador, inclusive referencias históricas inactivas. 404 si no existe. |
| GET /api/v1/fields/nearby?lat=...&lng=... | Resuelve el recinto activo más cercano dentro de 120 metros; caja geográfica y distancia exacta. 204 si no hay coincidencia. No es un mapa de recintos en un radio urbano. |

Los endpoints mantienen autenticación del recurso existente. Respuesta de detalle
con `source`, `sourceId`, `sourceUrl`, `sourceDate`, `verification`,
`access`, `availability`. Los registros OSM importados no tienen creador,
ni se pueden editar por usuarios. Los usuarios conservan sus permisos de edición
sobre sus propios registros. Desplegar el backend compatible antes del frontend.

## Staging de datos: sin conexión por defecto

La migración V034 es aditiva y crea los metadatos OSM, clave única por identidad
fuente y dos índices para búsqueda ordenada y resolución espacial.
No incluye cargas de datos automáticas.

Contrato del archivo CSV UTF-8 (encabezado exacto):

```
osm_type,osm_id,nombre,direccion,ciudad,latitud,longitud,acceso,fecha_fuente
```

Usar preferentemente el CSV conservador `catalog-promotable.csv` de la extracción
auditada (no el inventario bruto `catalog-all.csv`: contiene duplicados, pitches
genéricos, sin identificar o restringidos). El generador valida ID, tipo, fecha,
límites de coordenadas, restricciones de acceso y longitudes; filas sin nombre o
comuna identificada se excluyen. No sustituye la revisión de fuente; las canchas
con direcciones ausentes dicen “Dirección no informada”. El SQL prepara una
tabla temporal y filtra identidades OSM repetidas y colisión por nombre+comuna
normalizados. Una colisión con un registro existente requiere revisión manual;
no se sobrescribe ni se cambia su ID. Se conservan también ubicaciones inactivas.

```bash
# Solo genera SQL, no realiza conexiones ni inserciones.
python scripts/prepare-field-catalog.py catalog-promotable.csv catalog-preview.sql
# Ensayar exclusivamente contra una copia aislada PostgreSQL migrada con V034:
psql --dbname=atleta_catalog_test --file=catalog-preview.sql
```

El SQL contiene `ROLLBACK` por defecto. Puede consumir valores de secuencia en
PostgreSQL incluso aunque no persistan las filas; por eso el ensayo debe hacerse
en una copia aislada, nunca en beta/producción. Reporta filas elegibles, deduplicadas,
colisiones y filas de inserción. Solo tras revisar y autorizar el lote se puede
generar SQL de inserción persistente con `--commit`; ejecutar el SQL exige una
autorización aparte. El script no intenta conectarse automáticamente.
No existe sincronización automática ni eliminación: una actualización futura
de un recinto OSM requiere conciliación explícita. La carga es idempotente por
identidad y nombre/comuna, y no altera registros existentes.

## Pruebas

```bash
python -m unittest discover -s scripts -p test_prepare_field_catalog.py
./mvnw -Dtest=FieldCatalogIntegrationTest test
```

Los casos de prueba usan datos sintéticos y BD H2 aislada. Además verificar en
PostgreSQL de prueba el SQL generado antes de aceptar un lote real, y verificar
que un segundo ensayo/inserción en la copia no duplique filas. Nada de lo anterior
confirma accesibilidad física, disponibilidad o funcionamiento de un recinto.
