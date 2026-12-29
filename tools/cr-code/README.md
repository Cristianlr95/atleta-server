# CR-CODE-01 · ATLETA
Baseline QA8: 9683b84860f8caaa6d30b3856d40720ef03004b7. Integración gradual: no modificación de reglas de negocio ni despliegue.
- Los cambios en funciones deben tener CRAP < 10 con cobertura real disponible; CC >= 10 no puede cumplir el límite.
- Dryer compara todo el código del lenguaje, y bloquea pares >= 0.80 que intersectan líneas nuevas/modificadas. No equivale a porcentaje de duplicación.
- La deuda previa se registra, no se corrige masivamente. Borrados cerca de un límite pueden requerir revisión adicional. Cambios declarativos o sin funciones analizadas no son certificación de comportamiento.
- CI obtiene JaCoCo/LCOV fresco mediante las pruebas existentes. No hay aprobación automática cuando falla la cobertura, el parser o el checkout.
- Mutator: piloto separado y acotado; no se declara cobertura de mutación integral del sistema. Su habilitación global exige calibrar tiempos y mutantes equivalentes.
- Mantener los controles existentes y no desplegar desde esta rama. Revisión manual para seguridad, arquitectura, migraciones y móvil físico.

El job también exige el piloto de mutación sobre código real específico: positionLevel (app) o MatchNotFoundException (API), copiado a un directorio temporal, sin modificar fuentes originales. Su resultado no representa todo ATLETA. Los paquetes y parches están fijados por versión/hash, con licencia 0BSD.


## R2: alcance explícito y comparación acumulativa
- Push/dispatch en ramas aisladas usa siempre la base QA8 sellada. PR usa el SHA real de su base con el merge commit de checkout. La base debe ser un ancestro de HEAD; una comparación no ancestral se rechaza.
- El árbol seleccionado debe estar limpio (incluidos archivos nuevos ignorados que serían analizables). Solo se leen archivos rastreados regulares dentro de la ruta; no se ignoran symlinks rastreados.
- Java (.java) y TypeScript (.ts/.tsx/.mts/.cts, excepto declaraciones y tests). Se detectan errores AST nuevos en archivos cambiados. Un error con la misma huella que ya existía en la base se registra sin bloquear por sí solo.
- El reporte enumera todos los paths cambiados fuera de alcance y rangos cambiados sin función extraída; incluye pruebas, configuraciones, templates, estilos, declaraciones, constructores Java e inicializadores. Requieren revisión proporcional al riesgo, no son defectos automáticos. Declaraciones legítimas no se bloquean.
- `PASS_CHANGED_SCOPE_WITH_LIMITATIONS` indica que pasaron las funciones/pares efectivamente medidos y existen exclusiones o ningún cambio funcional medido. `review_required` es señal para revisión humana; `global_certified` siempre es false. `STATIC_ONLY` no certifica cobertura. El reporte de cobertura procede de las pruebas del workflow; no es prueba de cobertura global exacta.
- Limitaciones residuales: JaCoCo admite coincidencia aproximada por nombre/línea en sobrecargas; no se modificó ese mapeo ni se pretende una certificación inequívoca de cada sobrecarga. Cobertura no regresiva de funciones no tocadas, seguridad/autorización, consultas/latencia, contratos de API, migraciones, CSS/HTML, y ejecución móvil requieren gates independientes. No aprobar merges únicamente por esta métrica. Revisar cambios a workflows/herramientas con aprobación independiente antes de convertir el check en obligatorio.
