# ATLETA · PUSH-01 — contrato seguro de envío remoto

**Estado:** diseño técnico revisado, no implementación ni migración aprobada. Se preserva beta y el flujo in-app. Este trabajo establece lo necesario para convertir registro/revocación en un sistema remoto realmente operativo.

## 1. Evidencia
Bases API 8a528ffad4a0b14c3af82dc1b6149d25713440d1 y app f20dcbbed93c1cc5b18e9e1d489f959cc714159c:
- SocialService.createNotification centraliza nuevos AppNotification transaccionales. markNotificationAsRead guarda una modificación y no debe generar una segunda entrega.
- SocialController obtiene UUID del JWT para registrar/revocar. SocialService.registerPushToken busca por dispositivo/propietario y luego por token; puede reasignar token encontrado a otro usuario. No hay generación de sesión/vínculo de instalación verificado ni consentimiento remoto explícito. El método findByRecipientAndActiveTrue carece de consumidor de envío.
- PushTokenSyncService sincroniza tokens y flags por UUID. Revocación best effort con timeout; sin red no hay garantía remota. Permiso OS histórico no equivale a consentimiento actual del usuario.
- NotificationService distingue local, web, in-app y push. Candidato bloque 05 registra listeners antes de register(), aísla fallos y conserva bandeja. Esto no crea envío remoto.
- API sin transport/SDK FCM, outbox, worker ni credenciales. No se verificó google-services.json ni Firebase beta.

## 2. Decisiones
- **Apagado por defecto** ATLETA_PUSH_ENABLED=false. Activación sólo beta aislada, configuración de proyecto y autorización servidor requeridas y validadas. Con config incompleta, readiness push refleja estado separado; in-app no se cae ni bloquea acciones deportivas.
- FCM HTTP v1 o Admin SDK oficial con scope OAuth2 https://www.googleapis.com/auth/firebase.messaging. Priorizar ADC/Workload Identity Federation. Si no lo soporta infraestructura, cuenta de servicio de proyecto beta dedicada con privilegio mínimo, clave fuera de Git y rotación. Nunca server key legacy, credential en APK, token en logs ni transporte desde cliente.
- Verificar SDK Capacitor/Android real antes de adoptar migración recomendada de tokens antiguos a FID y AndroidConfigV2. Registrar identifierKind=TOKEN|FID, versión cliente y plataforma compatible explícita. No reinterpretar token como FID.
- Un evento lógico, varias entregas físicas. Outbox durable en misma transacción de AppNotification evita pérdida por rollback/reinicio. Fila por evento y suscripción consentida, con generación. FCM no garantiza exactly-once tras respuesta perdida: deduplicación local, colapso y fuente in-app auténtica.
- **Payload no sensible:** título fijo "Atleta", cuerpo "Tienes una actualización. Abre Atleta para verla." Sin nombre, alias, resultado, equipo, ubicación, UUID, email, URL/token, partido ni detalle. Abrir bandeja bajo sesión actual y autorización. TTL breve, colapso de aviso. HTTP 200 FCM no prueba recepción física.
- Inicialmente sólo amistad/equipo/partido y respuestas; excluir recordatorio autoemitido de formulario hasta decisión de producto. Sin reenviar históricos al activar. Límite por evento/usuario.
- Preferencias: conservar in-app independiente; mostrar permiso OS vs consentimiento remoto/sesión vs sincronización. Solicitar permiso desde acción explícita, no automáticamente.

## 3. Modelo aditivo propuesto
Reservar número de migración después de reconciliar ramas; no modificar V020. Inventariar duplicados/dispositivos nulos.

    push_subscription / extensión de token
      subscription_id; recipient_user_id; installation_id
      identifier_kind; identifier_value (tratamiento secreto/cifrado); platform; client_version
      consent_granted_at; consent_version; authorized_session_generation
      active; expires_at; last_seen_at; generation; updated_at
      UNIQUE activo (identifier_kind, identifier_value) y (installation_id, platform)

    push_outbox
      id; notification_id; subscription_id; subscription_generation
      created_at; available_at; expires_at; state
      attempt_count; lease_id; lease_until; result_category; provider_message_id
      UNIQUE (notification_id, subscription_id, subscription_generation)
      INDEX (state, available_at, id)
      FK notification -> notifications, subscription -> token/subscription
      Retención de terminales con ventana documentada.

- Installation ID aleatorio persistente por instalación, no UUID de atleta, sobrevive cambios de cuenta. No confiar sólo en valor declarado; renovación token nativo + sesión y protocolo autorizado de transferencia. No reasignar token asociado a otro usuario por mera coincidencia de string; transferencia explícita y generacional con verificación de instalación. Considerar desafío de posesión sin contenido sensible, si plataforma y flujo lo permiten.
- Registrar/renovar/revocar transaccional con bloqueo. Nueva asociación invalida generación vieja y pendientes. Revocación del dispositivo y cierre servidor invalidan generación correspondiente; no sólo llamada cliente best effort. Logout sin red: borrado local, cancelación avisos y revocación remota pendiente; expirar/renovar acota el problema, no prometer revocación instantánea. Baja/anonimización desactiva asociaciones y pendientes.
- Revocar permiso OS/consentimiento cancela futuros; offline se sincroniza cuando regresa red. TTL y payload genérico minimizan residual. No respaldar contenido privado en outbox; sólo referencias/generación. Identificador token secreto, nunca log.
- Cifrado de campo sólo con gestión operativa de claves y rotación probada. No añadir criptorutina propia.

## 4. Flujo y contratos

    TRANSACTION SocialService.createNotification()
      save new AppNotification
      if enabled AND recipient opted-in AND eligibleType:
        insert outbox for current active subscriptions
        uniqueness prevents duplicate records
    COMMIT
    in-app remains source of truth

    Worker (conditional bean, bounded batch)
      TX: claim READY due or expired lease using row locks/skip locked;
          assign unique lease, increment attempt, mark IN_FLIGHT; commit
      For each:
        verify current event eligibility + active subscription + consent + generation
        if mismatch/read/expired: cancel or expire
        else send generic push with bounded HTTP timeout outside DB tx
        TX: finalize only matching lease/generation
      no network while holding DB transaction, no internal sender public endpoint

State READY → IN_FLIGHT → ACCEPTED/RETRY/VERIFICATION_REQUIRED/UNREGISTERED/EXPIRED/CANCELLED/FAILED. ACCEPTED = accepted provider, not device display.
- Concurrent revoke between final recheck and provider send can't atomically recall provider message. Generation shrinks stale work, generic payload/short TTL minimize residual; explicitly test race. Client fetches only current user's authorized notifications.
- 429/503/500 transient: bounded exponential backoff + jitter, respect Retry-After, cap attempts/TTL. 401/403 auth/project mismatch: circuit stop and ops category, no retry storm. Invalid payload/config terminal, don't deactivate arbitrary token. Explicit UNREGISTERED deactivates only matching generation; future new events use refreshed token, not historical backfill.
- Interface PushTransport.send(DeliveryRequest): DeliveryOutcome; clock injection; fake transport in all CI, no live credentials/requests. Flag gates scheduler/startup. Free Render/Neon: event-triggered dispatch / bounded worker after measuring wake and DB cost; avoid perpetual keep-warm polling.
- Metrics agregados: queue depth/oldest age, accepted/retried/cancelled/failed/stale-token, latency, provider categories; no logs token/secret/raw payload/identificador personal.
- Foreground: update authorized counter/inbox and one optional generic in-app feedback; no duplicate LocalNotifications scheduling on provider-visible message. Click background opens authenticated inbox, not private domain ID. Ignore remote if revoked/disabled.

## 5. Orden de implementación
1. Cliente/contrato: consentimiento y vínculo instalación/sesión/generación, token/FID, registro/renovación/revocación, logout/offline/baja. Reconciliar Social/sesiones y mantener compatibilidad old APK, legado no habilitado para remoto.
2. Persistencia: migration aditiva PostgreSQL, Flyway info/validate, H2 sólo rápida. PostgreSQL real aislado obligatorio para bloqueo, unique y transacciones. Actualizar limpieza de fixtures. No migración remota ni históricos.
3. Worker + fake provider: lease, retry, idempotencia, límites, privacidad, reloj, métricas, cancelación/generación, reinicio/crash simulado. Revisión seguridad independiente.
4. Provider behind interface disabled: ADC/proyecto beta aislado, HTTP v1, manejo errores, timeouts, formato token/FID. Verificar versión nativa/Firebase; no generar claves o configurar proyectos sin autorización.
5. QA beta aislada con dos cuentas sintéticas y Samsung, SHA/verificación entorno, medir recepción y gasto, privacidad de pantalla bloqueada. GO producción sólo tras P0.

## 6. Matriz de aceptación

| Caso | Evidencia requerida antes GO |
|---|---|
| Flag off/config incompleta | 0 red, 0 scheduler, 0 secretos, in-app funciona; readiness push claro. |
| Rollback o commit repetido | Rollback 0 notificación/entrega; commit repetido 1 fila por clave lógica. |
| Dos workers y reinicio | Un lease por fila; stale lease no finaliza; recuperación tras crash. |
| Respuesta perdida con FCM aceptado | Posible repetición técnica, aviso genérico colapsado, bandeja un evento. |
| 429/5xx | Retry-After, jitter/TTL/límite; sin tormentas. |
| 401/403/config/payload inválido | Circuit stop/categoría, sin borrado de token indiscriminado o leaks. |
| UNREGISTERED/rotación | Sólo matching generation desactivada; nueva generación activa. |
| Cambio cuenta misma instalación | A jamás recibe detalle B ni B de A, cola anterior cancelada, bandeja aislada. |
| Logout red/offline/expiración | Online cancela futuros/pendientes, offline clear local, eventual revocación y TTL; no prometer cancelación ya en provider. |
| Consentimiento/permiso OS | Denegado nunca registra/envía; revocado detiene; reactivar explícito; in-app independiente. |
| Cuenta eliminada/evento leído | Pendientes cancelados; no nuevos. |
| Foreground/background/cerrado | Recepción física, refresh bandeja una vez, sin duplicado local, click auth correcta. |
| Bloqueo pantalla | Título/body genérico; ausencia alias/email/UUID/resultado/ubicación/URL. |
| Aislamiento beta y coste | APK/proyecto beta + cuenta provider beta, SHA, auditoría consumo, logs sin secretos. |
| Observabilidad | Accepted FCM ≠ recibido ≠ visible; errores no degradan flujo deportivo. |

## Fuentes primarias verificadas el 26/12/2026
- [Firebase · envío HTTP v1](https://firebase.google.com/docs/cloud-messaging/send/v1-api)
- [Firebase · tipos de mensaje](https://firebase.google.com/docs/cloud-messaging/customize-messages/set-message-type)
- [Firebase · errores y reintentos](https://firebase.google.com/docs/cloud-messaging/error-codes)
- [Firebase · tokens/FID](https://firebase.google.com/docs/cloud-messaging/manage-tokens)
- [Firebase · migración a FID](https://firebase.google.com/docs/cloud-messaging/migrate/tokens-to-fids)
- [Firebase · AndroidConfigV2](https://firebase.google.com/docs/cloud-messaging/send/v2-api)
- [Firebase · Admin SDK/ADC](https://firebase.google.com/docs/admin/setup)
- [Firebase · checklist seguridad](https://firebase.google.com/support/guides/security-checklist)
- [Firebase · TTL](https://firebase.google.com/docs/cloud-messaging/customize-messages/setting-message-lifespan)
- [Firebase · observación de entrega](https://firebase.google.com/docs/cloud-messaging/understand-delivery)

## Aceptación
**NO-GO push remoto:** contrato legado sin sender/worker/consentimiento vinculado; falta provider y Samsung. **GO iniciar PUSH-01** en rama aislada con pruebas anteriores. No se creó cuenta, proyecto, clave, migración, entrega remota, modificación DB real ni despliegue.
