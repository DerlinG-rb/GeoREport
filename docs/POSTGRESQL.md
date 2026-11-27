# Servidor local con PostgreSQL

La API Python utiliza PostgreSQL por defecto: `postgresql:///georeport`.
Android continúa llamando a la misma API HTTP; no necesita acceso directo al puerto 5432
ni cambios de APK por esta migración. La cuenta local de PostgreSQL debe permitir conectar
con el usuario del sistema operativo que ejecuta Python (en esta PC, `derlin`).

## Iniciar

Desde la raíz del proyecto:

```bash
python3 scripts/run_dev_server.py
```

PostgreSQL debe estar iniciado. El servidor HTTP escucha en `127.0.0.1:8080`.
Para Android por USB se conserva `adb -s SERIAL reverse tcp:8080 tcp:8080`.
El servidor debe permanecer ejecutándose para recibir consultas de la app.

La dependencia es Psycopg 2 (`institution/requirements.txt`); en esta PC ya está disponible.
En un entorno nuevo, cree un entorno virtual e instale las dependencias:

```bash
python3 -m venv .venv
.venv/bin/pip install -r institution/requirements.txt
.venv/bin/python scripts/run_dev_server.py
```

Para otro nombre de base o usuario configure una URL PostgreSQL mediante
`GEOREPORT_DATABASE_URL`, o pase `--database postgresql:///georeport`.
No incluya contraseñas de base de datos en el repositorio ni en la APK.
Los scripts de vinculación y provisión de cuentas usan el mismo destino por defecto.

## Datos existentes

La migración de esta PC importó a `georeport` 2 cuentas, 1 reporte de moderación,
1 decisión, 1 notificación y 1 verificador de contraseña. El origen no tenía sesiones
activas, lecturas de notificaciones ni recepciones institucionales.
El archivo `institution/received.sqlite3` se conserva como origen histórico.
Su copia `institution/received.sqlite3.FECHA.backup` está excluida de Git.
Las nuevas escrituras del servidor se realizan en PostgreSQL.

Para repetir la importación con la API detenida:

```bash
python3 scripts/migrate_to_postgres.py
```

El script crea primero una copia consistente de SQLite en modo de solo lectura.
Copia las tablas en orden de dependencia dentro de una única transacción PostgreSQL,
comprueba cada columna de cada registro y revierte la importación si encuentra un
registro diferente. Repetir la copia inmediatamente después de migrar es idempotente.
Después de utilizar la API, los cambios nuevos en PostgreSQL pueden causar conflictos
con el origen antiguo; no se sobrescriben datos para resolverlos automáticamente.

Los campos de fecha numérica usan BIGINT y DOUBLE PRECISION para conservar los
milisegundos y la precisión de sesiones/reintentos. Un bloqueo transaccional compartido
por los escritores conserva la exclusión de las operaciones que antes usaban
`BEGIN IMMEDIATE`, incluidas recepciones idempotentes, decisiones y reservas del correo.

PostgreSQL guarda sus archivos en el directorio del servicio local. Para consultar la base:

```bash
psql -d georeport
```

Para un respaldo de PostgreSQL:

```bash
pg_dump -Fc -d georeport -f /RUTA/PRIVADA/georeport.dump
```

## Alcance

El registro y el inicio de sesión de ciudadanos y administradores utilizan la API.
Las cuentas y sus perfiles se guardan en PostgreSQL; Android guarda una copia del
perfil y el token cifrado de la sesión. Reinstalar la app elimina esa copia, pero
permite iniciar sesión con la cuenta del servidor y recuperar nombre y celular.
El perfil permite editar esos campos; el correo y el rol no se aceptan como cambios.

Las contraseñas nuevas usan PBKDF2-HMAC-SHA256 con sal aleatoria y 600.000 iteraciones.
Se mantiene la verificación de los hashes antiguos importados por el operador.
El alta pública solo crea CIUDADANO; los administradores siguen siendo provisionados
por el operador. Registro y login requieren que la API y PostgreSQL estén disponibles.

Una cuenta creada con la versión anterior que solo existía en el teléfono no se
recupera del servidor si nunca se importó y ya se desinstaló la app. En ese caso
hay que registrarse de nuevo con la versión corregida. Si aún existe en el teléfono,
el operador puede usar `scripts/provision_server_account.py` antes de actualizar,
para importar su verificador y perfil sin solicitar la contraseña.

Los datos de cada reporte y la fotografía original se guardan en PostgreSQL junto a
su autor. «Mis reportes» recupera los reportes sincronizados al iniciar sesión en otro
dispositivo. Los ciudadanos pueden consultar sus propios reportes y los administradores
pueden revisarlos. Al actualizar el servidor se crea la tabla `report_details`.
Para completar los datos de los reportes anteriores, abra «Mis reportes» con conexión
en el dispositivo que aún tenga esos reportes y fotografías. Los detalles y fotografías
que solo existían en un dispositivo borrado no se pueden recuperar.

## Pruebas

La base `georeport_migration_test` está separada de los datos reales. Cada prueba crea
un esquema temporal propio y lo elimina al terminar:

```bash
GEOREPORT_TEST_DATABASE_URL=postgresql:///georeport_migration_test python3 -m unittest institution.test_server institution.test_login institution.test_inbox institution.test_registration institution.test_postgres_migration
```

Sin esa variable, las pruebas existentes usan archivos SQLite temporales; las pruebas
específicas de migración a PostgreSQL se omiten. SQLite queda disponible para pruebas
y migraciones explícitas; el servidor no vuelve a SQLite si PostgreSQL falla.

Referencias: [transacciones de Psycopg](https://www.psycopg.org/docs/usage.html),
[bloqueos transaccionales de PostgreSQL](https://www.postgresql.org/docs/17/functions-admin.html).
