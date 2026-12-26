# QA3: acceso con correo o nombre de usuario

El endpoint `POST /api/v1/athletes/login` conserva el cuerpo JSON histórico
`{"email":"identificador","password":"contraseña"}`. La propiedad `email`
acepta correo o el alias deportivo del perfil. Nunca representa el nombre civil.
No cambian el contrato de respuesta, tokens, registro ni recuperación por correo.

## Resolución segura

- Los identificadores con @ se resuelven exclusivamente como correo.
  Se conserva la búsqueda exacta de cuentas legadas y el fallback a minúsculas.
  Nunca se intenta autenticar un alias con forma de correo.
- Los demás identificadores se comparan con el alias completo, sin distinción
  de mayúsculas/minúsculas y sin espacios exteriores. Se consultan como máximo
  dos identidades activas. Solo un resultado inequívoco puede autenticarse.
- Los perfiles sin alias, Google sin contraseña, alias ambiguos y cuentas
  eliminadas no pueden iniciar sesión por alias. Los usuarios con alias
  ambiguo o con @ pueden ingresar con correo y corregir su alias desde su
  perfil. No se reasignan ni renombran automáticamente datos históricos.
- Credenciales incorrectas, alias inexistente/ambiguo o cuenta eliminada
  devuelven el mismo 401 sin detalles. Se verifica un hash ficticio para
  candidatos no disponibles, sin intentar contraseñas contra varias cuentas.
- No hay cambios en tablas ni migraciones, permisos, almacenamiento de
  contraseñas o duración de sesiones. La unicidad de alias normalizados no
  está garantizada por el esquema histórico y no se modifica aquí: una
  colisión concurrente se rechaza en lugar de elegir una cuenta.

## Verificación

`AthleteServiceTest` cubre resolución por correo y alias, coincidencias
ambiguas, la separación de espacios de nombres y cuentas eliminadas.
`AthleteControllerIntegrationTest#loginWithUniqueAliasAndEmailResolvesSameAccountAndRejectsUnsafeAliases`
prueba el endpoint real, con datos sintéticos y transacción de test, no con
usuarios reales. Angular conserva la clave histórica y expone el campo como
«Correo o nombre de usuario»; su test de acceso con cuenta nueva verifica
ambos identificadores. Publicar la API antes del cliente para que clientes
antiguos sigan funcionando, y validar la versión desplegada antes de repartir
la APK QA3.
