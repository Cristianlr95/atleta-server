# Backlog de continuidad del backend ATLETA

El roadmap maestro se mantiene en `atleta-app/docs/roadmap-maestro-20261201.md`.
Base de esta auditoría: `5a72fa6`. **NO-GO de producción o distribución Android.**

| Prioridad | Tarea | Estado / criterio de cierre |
|---|---|---|
| P1 | DS-06F.2C.2: Contrato de conflictos de amistad | Implementado y verificado en PostgreSQL de QA. Distingue pendiente, aceptada y decisión previa con 409. |
| P1 | DS-06: concurrencia de amistad | Pendiente: probar A→B y B→A simultáneos sobre PostgreSQL y preservar una sola solicitud y notificación. V008 garantiza unicidad por par ordenado; no asumir unicidad de la pareja no ordenada. |
| P1 | DS-06: política tras rechazo/cancelación | Pendiente de definición antes de cambiar el comportamiento de reenvío o migrar datos. |
| P2 | Suite completa y dispositivos | Continuar pruebas backend restantes que no finalizaron en el runner y validar entrega push real en QA, sin tocar producción. |

### ATLETA-DOT-01D

- SOCIAL-CONC-01 reproducido: doble alta y doble aviso en 2/5 pares opuestos. Decisiones sobre una misma fila: un ganador y un 409 en 5/5. Propuesta de bloqueo por pareja; sin implementación ni cambio de migraciones. [Informe y ejecución reproducible](qa/dot-01-social-concurrency.md).
