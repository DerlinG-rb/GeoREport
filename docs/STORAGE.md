# Almacenamiento de la app

- Cuentas y perfiles: PostgreSQL del servidor. Registro y login se realizan mediante la API; el registro público crea ciudadanos. Android guarda en `georeport_users` una copia del perfil y el correo de sesión, sin la contraseña ni su hash para cuentas remotas. El token se guarda cifrado con Android Keystore. Al reinstalar se vuelve a iniciar sesión contra el servidor y se recupera el perfil.

- Reportes: PostgreSQL guarda los datos completos y la fotografía original, vinculados a la cuenta autenticada. Android mantiene el historial en SQLite privado (`georeport_reports.db`) para consultas sin conexión y conserva los reportes pendientes. Al abrir «Mis reportes», la app recupera el historial y sincroniza los reportes de esa cuenta que todavía estén en el teléfono. La primera apertura de SQLite migra el JSON anterior en una transacción. Si el JSON está corrupto, se conserva y el guardado falla.
- Evidencias: `filesDir/report_photos`. Se importan mediante el selector del sistema, sin permisos generales de almacenamiento. Se conservan los originales, incluidos sus metadatos. Límite de 20 MiB y 100 megapíxeles por imagen; la vista previa se decodifica con muestreo hasta 1280 píxeles de lado mayor y aplica la orientación EXIF sin modificar el original. La copia se escribe primero como `.pending` y se renombra al terminar con la extensión detectada del contenido, no la proporcionada por el usuario. Copia, lectura y guardado de reportes se realizan fuera del hilo de interfaz.
- Cámara: `cacheDir/camera_photos`. Es el único directorio expuesto por FileProvider, que no está exportado. Las capturas temporales se eliminan tras importarlas o cancelar. Los archivos parciales también se eliminan si la importación falla.
- Al reemplazar o quitar una foto se consulta primero si pertenece a un reporte. Los borradores y capturas sin uso de más de 24 horas se limpian al abrir la pantalla; se protege la selección restaurada. Los reportes guardados no se purgan automáticamente.
- Mapas: caché interna descartable, con límite configurado de 64 MiB y objetivo de reducción de 48 MiB. No se guardan evidencias en almacenamiento externo compartido.
- Copias automáticas de Android: desactivadas y excluidas también de transferencia entre dispositivos. Tras reinstalar la app o cambiar de teléfono, iniciar sesión y abrir «Mis reportes» recupera el historial sincronizado. Las fotos se descargan al visualizar los reportes. Los borradores y reportes pendientes se pierden si se borran los datos de la aplicación antes de sincronizarlos.

La protección de los archivos se basa en el sandbox privado de Android; no se añade cifrado propio a la base de datos ni a las fotos.

## Verificación

`./gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug`

Con un dispositivo de pruebas conectado: `./gradlew.bat :app:connectedDebugAndroidTest`. Las pruebas de almacenamiento usan bases aisladas y archivos temporales. Verificar además cámara cancelada, selección desde un proveedor externo, rotación, falta de espacio y conservación de la foto después de guardar y empezar otro reporte.

## Correcciones de Home

- La vista previa inicializa `inSampleSize = 1` antes de calcular el muestreo. El valor predeterminado cero provocaba una división entre cero tanto para cámara como para galería.
- OSM usa HTTPS, identificación explícita `GeoREport/1.0 (com.example.georeport)` después de cargar preferencias, directorios de caché creados antes de inflar el mapa y zoom limitado al rango de teselas. Se mantienen dos descargas simultáneas como máximo, sin descargas masivas ni preventivas. La atribución queda visible debajo del mapa. Véase la [política del proveedor](https://operations.osmfoundation.org/policies/tiles/).
- Las teselas necesitan conexión a Internet la primera vez; disponer de coordenadas GPS no garantiza conexión. La selección de un punto funciona independientemente de la descarga de teselas.
- La prueba instrumental de foto pequeña verifica orientación, extensión y conservación exacta de bytes después de eliminar la captura temporal; la prueba de foto grande cubre el fallo de muestreo y el límite de la vista previa.

## Administración y seguimiento (v2)

La base SQLite ahora incluye identificadores estables y las tablas `workflow`,
`events` y `attempts`; la migración desde v1 conserva todos los reportes y fotografías.
La interfaz consulta/escribe mediante `ReportService`, que aplica identidad,
propiedad y transiciones. Las cuentas nuevas utilizan registro y autenticación en PostgreSQL; las cuentas
locales antiguas se pueden importar desde el ordenador si todavía existen. Consulte [DEMO.md](DEMO.md)
para autorización local, inicialización administrativa, API y límites del prototipo.

## Servidor PostgreSQL

La API Python almacena cuentas, reportes con evidencia, decisiones, notificaciones,
lecturas y recepciones institucionales en PostgreSQL local.
Consulte [POSTGRESQL.md](POSTGRESQL.md) para conexión, migración y respaldos.
