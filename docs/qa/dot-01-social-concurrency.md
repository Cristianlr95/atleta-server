# DOT-01D | Concurrencia de amistad

Base backend `3da23070c43ebec314d41794b9ed22bdbe29cb6f`; solo diagnóstico, sin cambios de comportamiento. API real Java 21, PostgreSQL 17.12 nuevo en loopback, 31/31 migraciones y cuentas sintéticas. No extrapolar al backend local de 33 migraciones.

## Reproducir

Levantar la API en perfil dev, desactivar semilla automática y tareas programadas, usar un PostgreSQL nuevo y desechable, una clave JWT temporal y puertos de loopback. Ejecutar:

```sh
python3 scripts/qa/social_concurrency.py --api http://127.0.0.1:58081/api/v1 --runs 5 --disposable-db
```

El script no admite hosts externos ni sigue redirecciones. Crea cuentas únicas de QA, sincroniza dos hilos justo antes de enviar HTTP y luego consulta estado y notificaciones. La carrera HTTP es probabilística, no sincroniza los hilos dentro de la transacción. Destruir la base al terminar. Los resultados de ejemplo no contienen UUID, credenciales ni tokens.

## Resultado observado

- **Envíos opuestos A→B y B→A:** 2/5 dieron 201+201, dos filas pendientes y dos avisos. Las otras tres dieron 201+409, una fila y un aviso.
- **Aceptar y rechazar simultáneamente la misma solicitud:** 5/5 dieron un 200, un 409, un único estado final y un aviso de respuesta. Cuatro conflictos fueron `CONCURRENT_UPDATE_CONFLICT`; el restante fue `FRIENDSHIP_REQUEST_ALREADY_DECIDED`. Ganó aceptación dos veces y rechazo tres veces; no se presume prioridad de una acción.
- **Causa:** `SocialService.createFriendRequest` consulta ambos sentidos antes de insertar. Si las dos lecturas ocurren antes de que el otro commit sea visible, ambas escrituras siguen. `V008` solo impone unicidad por par ordenado. En una decisión sí compiten por la misma fila versionada y el conflicto optimista revierte la transacción perdedora y su aviso.

## Propuesta, no implementada

Después de conciliar las 33 migraciones del backend local, serializar la creación usando bloqueos transaccionales de los perfiles en un orden canónico por UUID. Todos los productores del mismo flujo deben adquirir esos bloqueos antes de consultar el par y antes de insertar o notificar. La segunda operación reevalúa el estado publicado y responde 409 sin emitir otro aviso. No tocar la política después de rechazo/cancelación. Mantener el control optimista en decisiones; probar atomicidad del aviso y que ambos códigos 409 refresquen la vista.

Agregar una prueba PostgreSQL determinista con dos conexiones y una barrera controlada, además de estrés HTTP repetido. Si se considera más adelante una restricción por pareja no ordenada, primero auditar históricos y las políticas de reenvío; aquí no se propone aplicarla. **NO-GO de producción.**
