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

### Envío local con Gmail

En la cuenta remitente de Gmail, activa la verificación en dos pasos y genera una contraseña de
aplicación. El servidor Python usa la dirección completa de esa cuenta como remitente y se conecta
a `smtp.gmail.com` por TLS en el puerto `465`. Tu equipo necesita conexión a Internet para enviar.
[Contraseñas de aplicación de Google](https://support.google.com/mail/answer/185833?hl=es)

Genera una vez el secreto de recuperación y guárdalo en un gestor de contraseñas. Usa el mismo
valor en los siguientes reinicios.

```bash
python3 -c 'import secrets; print(secrets.token_hex(32))'
```

Desde la raíz del proyecto, con PostgreSQL iniciado, ejecuta en Bash lo siguiente. Cambia la
dirección de ejemplo por la cuenta remitente e introduce cada secreto cuando se te pida.

```bash
export GEOREPORT_SMTP_USER='tu-georeport@gmail.com'
read -rsp 'Contraseña de aplicación de Gmail: ' GEOREPORT_SMTP_APP_PASSWORD; printf '\n'
read -rsp 'Secreto de recuperación de GeoREport: ' GEOREPORT_RESET_SECRET; printf '\n'
export GEOREPORT_SMTP_APP_PASSWORD GEOREPORT_RESET_SECRET
python3 scripts/run_dev_server.py
```

Si ya tienes Resend configurado, el servidor lo usa cuando las dos variables de SMTP están vacías.
El correo de aprobación o rechazo se registra como aceptado cuando el proveedor acepta el envío.

### Recuperar contraseña

En «¿Olvidaste tu contraseña?», escribe el correo de tu cuenta de GeoREport. Para las cuentas
registradas se envía un código de ocho dígitos. En Android, ingresa el código y confirma tu nueva
contraseña. El código vence a los diez minutos y admite cinco intentos fallidos. Pedir otro
código invalida el anterior. Completar el cambio revoca las sesiones de inicio de sesión anteriores.

Si usa un proxy HTTPS, puede configurar `GEOREPORT_TRUSTED_PROXY` con su IP directa para que el
límite por IP use la dirección del visitante. El proxy debe sobrescribir `X-Real-IP` con esa
dirección. El acceso directo al servidor interno debe quedar reservado al proxy en producción.

### Portal institucional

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
