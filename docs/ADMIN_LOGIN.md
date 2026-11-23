# Acceso administrativo con un solo login

El administrador utiliza el correo y la contraseña de la app para autenticar también su cuenta
en el servidor. El panel ya no muestra «Conectar servidor» ni pide una clave de integración
para enviar a instituciones. El servidor consulta el rol provisionado; el cliente no puede
elegirlo ni concederse permisos. El resto de las transiciones, confirmaciones, notificaciones,
autorizaciones de RA y comprobantes se conserva.

## Preparación del servidor local por USB

Las cuentas nuevas de ciudadanos se crean desde el registro de la app y se guardan
en PostgreSQL. Tanto ciudadanos como administradores inician sesión contra la API;
no se necesita una cuenta local previa ni vinculación para un registro nuevo.
Para importar una cuenta antigua que aún exista en una instalación debug, use:

```bash
python3 scripts/provision_server_account.py --email admin@prueba.com --serial SERIAL
python3 scripts/run_dev_server.py
adb -s SERIAL reverse tcp:8080 tcp:8080
./gradlew :app:assembleDebug
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

El script de vinculación copia únicamente el verificador de contraseña (sal y hash), nunca
la contraseña, y conserva el rol existente. No hay un endpoint público para crear administradores.
No debe ejecutarse de nuevo en cada login: al ejecutarlo revoca las sesiones anteriores de esa cuenta.
La base del servidor es PostgreSQL local (`georeport`). El archivo histórico
`institution/received.sqlite3` y su respaldo se conservan. Consulte [POSTGRESQL.md](POSTGRESQL.md).

`gradle.properties` configura `http://127.0.0.1:8080` para el desarrollo por USB. El servidor
debe permanecer ejecutándose en el ordenador y hay que repetir `adb reverse` si se pierde
la conexión. Para emulador se puede usar el mismo reverse o sobrescribir la URL con
`-PinstitutionUrl=http://10.0.2.2:8080`. Para otro servidor, use su URL; en release se exige HTTPS.

## Sesión y reportes anteriores

Después de actualizar, una sesión administrativa antigua sin credencial remota vuelve al login.
Las sesiones nuevas duran 30 días y se guardan cifradas con Android Keystore, sin guardar la
contraseña. Al cerrar sesión se elimina la copia local y se intenta revocar el token en el
servidor; si no hay red, el token remoto vence en su fecha original. El login administrativo
necesita que el servidor esté disponible; los errores no conceden una sesión local privilegiada.
El inicio de sesión ciudadano también necesita conexión con la API.

Antes de decidir un reporte local, el administrador sincroniza automáticamente su ID, categoría,
fecha y correo del autor. Los reportes ya guardados no se borran. La importación exige el rol
administrativo y rechaza cambios de autor o contenido de un ID existente. El correo de decisión
se dirige al autor original, no al administrador. La fotografía y la descripción se envían
a la institución únicamente después de la confirmación existente.

## Correo y portal institucional

Para enviar correos reales se requieren `RESEND_API_KEY` y `GEOREPORT_MAIL_FROM` en el entorno
del servidor antes de iniciarlo. Sin estas variables, el reporte puede aprobarse/rechazarse,
pero la notificación muestra «Servicio de correo sin configurar» y permite reintentar después
de configurarlo. No se simula una entrega exitosa.

Para el portal web, exporte `GEOREPORT_PORTAL_TOKENS` y `GEOREPORT_INTEGRATION_TOKEN` según
`DEMO.md` antes de ejecutar el servidor; el lanzador conserva las variables existentes.
Si no existen, genera claves temporales solo en memoria para poder probar desde Android.
El acceso al portal sigue siendo independiente y restringido a cada institución.

## Verificación

```bash
python3 -m unittest institution.test_server institution.test_login -v
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.example.georeport.ServerSessionInstrumentedTest
```
