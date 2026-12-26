# Recuperación selectiva 26/12/2026
Base oficial API 7a85c214. Se recuperan únicamente diferencias útiles de vs/atleta-technical-01 y CAP02, no los archivos completos de ramas antiguas.

- Registro push: verificar por token incluso en rotación de dispositivo. Rechazar toda asociación a otra cuenta, activa o revocada. La transferencia legítima requiere el protocolo de instalación/sesión descrito en PUSH-01; no se habilita FCM ni se altera el almacenamiento existente. El dueño de una fila no se modifica.
- Lectura de notificación: consulta acotada por destinatario, mismo error genérico para ID ajeno o inexistente.
- Búsqueda social: límite de 50 puntos de código y 12 resultados en repositorio; se conserva el contrato y se oculta el email en respuestas. Revisar búsqueda por email antes de cambiar el producto.
- Equipo: regresión de rollback por fallo tardío del fundador; se fuerza flush previo y verifica equipo, estadísticas y membresía. No DDL, migración ni DB real.
- Los controles de roles, cierre, OVR e historial ya cubiertos por main permanecen intactos.
