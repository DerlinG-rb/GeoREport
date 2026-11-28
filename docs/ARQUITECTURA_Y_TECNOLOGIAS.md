# Arquitectura y tecnologías de GeoREport

GeoREport se compone de una aplicación Android en Kotlin, un servidor HTTP en Python y un portal web institucional. Android guarda una copia local de los reportes en SQLite y sincroniza con PostgreSQL mediante la API. Este documento acompaña al [catálogo de funcionalidades](FUNCIONALIDADES.md) y muestra qué tecnología y código intervienen en cada operación.

## Arquitectura general

```mermaid
flowchart LR
    subgraph Mobile["Aplicación Android"]
        UI["Pantallas en Kotlin y vistas Android"]
        Logic["ReportService y reglas de dominio"]
        Local["SQLite, archivos y preferencias privadas"]
        Clients["ModerationClient e InstitutionClient"]
        UI --> Logic
        UI --> Clients
        Logic --> Local
        Logic --> Clients
    end
    subgraph Backend["Servidor Python"]
        API["Servidor HTTP y rutas de la API"]
        M["Cuentas, reportes y moderación"]
        R["Recepción institucional"]
        Worker["Procesador de correos"]
        DB[("PostgreSQL")]
        API --> M
        API --> R
        M --> DB
        R --> DB
        Worker --> DB
    end
    Clients -->|"HTTP en debug / HTTPS en release"| API
    Browser["Portal web"] -->|"Fetch y JSON"| API
    Worker -->|"SMTP o HTTPS"| Mail["Gmail o Resend"]
```

| Componente | Responsabilidad | Código |
| --- | --- | --- |
| Presentación Android | Las Activities controlan formularios, navegación, permisos y respuestas de la interfaz. Las pantallas combinan layouts XML con View Binding y vistas creadas en Kotlin. Usan AppCompat y Material Components. Las corrutinas con `lifecycleScope` y `Dispatchers.IO` ejecutan operaciones de disco o red fuera del hilo principal. | [Paquete ui](../app/src/main/java/com/example/georeport/ui) · [Layouts](../app/src/main/res/layout) |
| Dominio y servicio | El dominio define roles, estados, transiciones, categorías y geometría. `ReportService` aplica las reglas de acceso y coordina persistencia, sincronización, visibilidad en RA y derivación. | [Paquete domain](../app/src/main/java/com/example/georeport/domain) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) |
| Datos Android | `ReportStore` y `PhotoStorage` guardan registros y archivos. `UserStore` conserva datos de perfil y `ServerSession` protege la copia local de la sesión. Los clientes de red convierten las operaciones en solicitudes HTTP. | [Paquete data](../app/src/main/java/com/example/georeport/data) |
| Servidor y portal | `ThreadingHTTPServer` atiende la API y sirve los archivos del portal. `Moderation` administra cuentas y decisiones, y `Repository` registra recepciones institucionales. Ambos usan la conexión definida en `database.py`. | [server.py](../institution/server.py) · [moderation.py](../institution/moderation.py) · [database.py](../institution/database.py) · [Portal](../institution/portal) |

## Tecnologías por funcionalidad

### Acceso y cuenta

| Funcionalidad | Tecnología y aplicación | Implementación |
| --- | --- | --- |
| Bienvenida y navegación por rol | Activities e Intents de Android. La navegación consulta la identidad activa y el rol obtenido del servidor. | [WelcomeActivity.kt](../app/src/main/java/com/example/georeport/ui/auth/WelcomeActivity.kt) · [SessionNavigation.kt](../app/src/main/java/com/example/georeport/ui/common/SessionNavigation.kt) |
| Registro e inicio de sesión | Formularios XML con View Binding, validación en Kotlin y solicitudes JSON al servidor. El alta pública registra el rol ciudadano. El servidor verifica las contraseñas nuevas con PBKDF2-HMAC-SHA256 y sal aleatoria, y asocia la sesión con una cuenta en PostgreSQL. | [RegisterActivity.kt](../app/src/main/java/com/example/georeport/ui/auth/RegisterActivity.kt) · [AuthValidator.kt](../app/src/main/java/com/example/georeport/data/AuthValidator.kt) · [LoginActivity.kt](../app/src/main/java/com/example/georeport/ui/auth/LoginActivity.kt) · [moderation.py](../institution/moderation.py) |
| Mantener o cerrar sesión | Credencial Bearer en la API. La app guarda el token de inicio de sesión en preferencias privadas, cifrado con AES-GCM mediante una clave de Android Keystore. El servidor guarda el hash del token de sesión y su vencimiento. Al salir, Android borra la copia local y solicita la revocación remota. | [ServerSession.kt](../app/src/main/java/com/example/georeport/data/ServerSession.kt) · [ModerationClient.kt](../app/src/main/java/com/example/georeport/data/ModerationClient.kt) |
| Editar perfil | Material Components y View Binding presentan el formulario. El servidor valida y guarda nombre y celular. Android actualiza su copia en `SharedPreferences`. | [ProfileActivity.kt](../app/src/main/java/com/example/georeport/ui/profile/ProfileActivity.kt) · [UserStore.kt](../app/src/main/java/com/example/georeport/data/UserStore.kt) · [moderation.py](../institution/moderation.py) |
| Recuperar contraseña | Android solicita y valida el código con la API. Python usa `secrets` y HMAC-SHA256 para generar y verificar códigos, y almacena los datos de vencimiento e intentos en PostgreSQL. El restablecimiento mediante enlaces anteriores se conserva en una página HTML con JavaScript y `fetch`. | [LoginActivity.kt](../app/src/main/java/com/example/georeport/ui/auth/LoginActivity.kt) · [moderation.py](../institution/moderation.py) · [reset-password.js](../institution/portal/reset-password.js) |

### Captura y seguimiento de incidencias

| Funcionalidad | Tecnología y aplicación | Implementación |
| --- | --- | --- |
| GPS del formulario | Google Play Services Location proporciona `FusedLocationProviderClient`. `fetchRealGpsLocation()` pide una posición de alta precisión y `fallbackToLastLocation()` intenta usar la última lectura disponible. Android gestiona el permiso de ubicación precisa o aproximada. | [HomeActivity.kt](../app/src/main/java/com/example/georeport/ui/home/HomeActivity.kt) · [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) |
| Mapa y marcador | osmdroid muestra teselas de OpenStreetMap en `MapView`. `GpsMyLocationProvider` y `MyLocationNewOverlay` muestran la posición del dispositivo. Los eventos del mapa y el arrastre del `Marker` permiten fijar las coordenadas del incidente. | [HomeActivity.kt](../app/src/main/java/com/example/georeport/ui/home/HomeActivity.kt) · [activity_home.xml](../app/src/main/res/layout/activity_home.xml) |
| Dirección a partir del mapa | `android.location.Geocoder` hace geocodificación inversa. El código usa la API con callback desde Android 13 y mantiene la llamada compatible con versiones anteriores. Si el proveedor no devuelve dirección, el campo muestra las coordenadas. | [HomeActivity.kt, resolveAddressFromCoordinates](../app/src/main/java/com/example/georeport/ui/home/HomeActivity.kt) |
| Tomar o seleccionar una fotografía | Las Activity Result APIs usan `TakePicture` para invocar la cámara del sistema y `GetContent` para seleccionar una imagen. `FileProvider` entrega una URI temporal a la cámara con acceso limitado al archivo de captura. | [HomeActivity.kt](../app/src/main/java/com/example/georeport/ui/home/HomeActivity.kt) · [file_paths.xml](../app/src/main/res/xml/file_paths.xml) |
| Guardar y previsualizar fotografías | Kotlin copia la evidencia a archivos privados. `BitmapFactory` genera vistas reducidas y `ExifInterface` permite corregir la orientación al mostrarlas. Para restaurar una evidencia sincronizada, el cliente descarga los bytes con una solicitud autenticada. | [PhotoStorage.kt](../app/src/main/java/com/example/georeport/data/PhotoStorage.kt) · [ModerationClient.kt](../app/src/main/java/com/example/georeport/data/ModerationClient.kt) |
| Categoría y revisión previa | Material Components aporta el selector y los chips. `IncidentTypes` define el catálogo en Kotlin. `HomeActivity` controla las etapas de captura, revisión y envío. | [IncidentTypes.kt](../app/src/main/java/com/example/georeport/domain/IncidentTypes.kt) · [HomeActivity.kt](../app/src/main/java/com/example/georeport/ui/home/HomeActivity.kt) |
| Crear y sincronizar reportes | `IncidentReport` identifica cada registro con UUID. `SQLiteOpenHelper` lo guarda en una transacción y la API recibe sus campos como JSON. La evidencia viaja codificada en Base64 y se guarda como bytes en PostgreSQL. Si falla la subida, la actualización del historial reintenta los pendientes de la cuenta. | [ReportStore.kt](../app/src/main/java/com/example/georeport/data/ReportStore.kt) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) · [ModerationClient.kt](../app/src/main/java/com/example/georeport/data/ModerationClient.kt) |
| Historial y seguimiento | `ReportsActivity` sincroniza y muestra el listado autorizado por el servicio. El detalle combina reportes, estados y eventos de SQLite con las decisiones recuperadas del servidor. | [ReportsActivity.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) |
| Búsqueda y filtros | Kotlin filtra la colección autorizada en memoria. `java.text.Normalizer` permite buscar con o sin tildes. Material Components aporta el panel inferior para filtrar por estado, categoría y fecha o cambiar el orden. | [ReportFilters.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportFilters.kt) · [ReportFiltersSheet.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportFiltersSheet.kt) |
| Campana y avisos de Android | Inicio consulta la bandeja por HTTP cada 15 segundos. `JobScheduler` consulta en segundo plano con un intervalo solicitado de 15 minutos. `NotificationManager` muestra aprobaciones nuevas con permiso y un enlace a Inicio. Las preferencias privadas conservan la bandeja, las lecturas pendientes y los avisos ya mostrados por cuenta. | [ApprovalInbox.kt](../app/src/main/java/com/example/georeport/notifications/ApprovalInbox.kt) · [ApprovalNotificationJob.kt](../app/src/main/java/com/example/georeport/notifications/ApprovalNotificationJob.kt) · [moderation.py](../institution/moderation.py) |

### Revisión, correo y recepción institucional

| Funcionalidad | Tecnología y aplicación | Implementación |
| --- | --- | --- |
| Revisar, aprobar o descartar | `ReportPolicy` define las transiciones en Kotlin. El inicio de revisión se registra en SQLite. La API valida el rol administrativo y guarda la aprobación o el rechazo junto con la notificación en una transacción. Android replica la decisión usando su identificador. | [ReportPolicy.kt](../app/src/main/java/com/example/georeport/domain/ReportPolicy.kt) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) · [moderation.py](../institution/moderation.py) |
| Comparar duplicados | Kotlin selecciona candidatos de la misma categoría. `android.location.Location.distanceBetween()` calcula la distancia cuando hay coordenadas. La interfaz combina ese dato con la cercanía de fecha y la evidencia para que el administrador decida. | [ReportsActivity.kt, compareReports](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) |
| Enviar correos y consultar reintentos | Un hilo del servidor procesa las colas persistentes de moderación y recuperación. Con Gmail usa `smtplib.SMTP_SSL` y `EmailMessage`. Con Resend usa `urllib.request` y JSON por HTTPS. El administrador puede consultar el estado o reprogramar un correo fallido dentro de las reglas del servidor. | [server.py](../institution/server.py) · [moderation.py](../institution/moderation.py) · [Configuración del correo](ADMIN_LOGIN.md) |
| Derivar a una entidad simulada | `InstitutionClient` usa `HttpURLConnection` y una solicitud JSON autenticada. Android vuelve a codificar una copia como JPEG sin EXIF. El servidor vincula el envío a la combinación de reporte y entidad y devuelve el comprobante existente si se reintenta con el mismo contenido. | [InstitutionClient.kt](../app/src/main/java/com/example/georeport/data/InstitutionClient.kt) · [server.py, Repository](../institution/server.py) |
| Controlar envíos y resolver | `ReportsActivity` presenta la bandeja y los intentos. `ReportService` actualiza SQLite al confirmar la recepción y al marcar el reporte como resuelto. | [ReportsActivity.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) |
| Descargar registro mensual | `ReportService` verifica el rol administrativo. SQLite obtiene la última atención de cada reporte en los 30 días recientes. Android usa `CreateDocument` para escribir el CSV en la ubicación elegida por el administrador. | [ReportStore.kt](../app/src/main/java/com/example/georeport/data/ReportStore.kt) · [MonthlyReportExport.kt](../app/src/main/java/com/example/georeport/data/MonthlyReportExport.kt) · [ReportsActivity.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) |
| Emitir documento PDF | `ReportService` autoriza el acceso administrativo. El registro se lee de SQLite y se filtra por estado y período. `PdfDocument` y `Canvas` dibujan la tabla en páginas A4, con encabezados y pies repetidos. `CreateDocument` permite elegir dónde guardarla. | [ReportRegister.kt](../app/src/main/java/com/example/georeport/data/ReportRegister.kt) · [ReportRegisterPdf.kt](../app/src/main/java/com/example/georeport/data/ReportRegisterPdf.kt) · [ReportsActivity.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) |
| Consultar el portal | HTML, CSS y JavaScript del navegador. `fetch` consulta las rutas de la API con la clave de la entidad. El servidor limita el listado y el detalle a esa entidad. Gestión de Riesgos tiene una vista propia y el servidor comprueba que el reporte tenga una aprobación antes de guardarlo en la bandeja. | [Portal general](../institution/portal/index.html) · [Portal de Gestión de Riesgos](../institution/risk_portal/index.html) · [portal.js](../institution/portal/portal.js) |

### Incidencias cercanas y realidad aumentada

| Funcionalidad | Tecnología y aplicación | Implementación |
| --- | --- | --- |
| Ubicación para RA | `LocationManager` solicita actualizaciones a los proveedores GPS y de red de Android. `goodPosition()` y `queryPosition()` evalúan antigüedad y precisión con umbrales distintos para marcadores y lista. | [NearbyActivity.kt](../app/src/main/java/com/example/georeport/ui/ar/NearbyActivity.kt) |
| Vista previa de la cámara | Camera2 abre la cámara trasera y renderiza la imagen en una `TextureView`. La vista ajusta la rotación y las proporciones de la imagen para usarla como fondo. | [NearbyActivity.kt, openCamera](../app/src/main/java/com/example/georeport/ui/ar/NearbyActivity.kt) |
| Orientación y marcadores | `SensorManager` lee `TYPE_ROTATION_VECTOR`. El código suaviza la orientación con cuaterniones, emplea `GeomagneticField` para estimar la declinación magnética y proyecta el rumbo en coordenadas de pantalla. Una vista personalizada dibuja los marcadores con `Canvas`. El mecanismo es una proyección geográfica de reportes registrados. | [NearbyActivity.kt](../app/src/main/java/com/example/georeport/ui/ar/NearbyActivity.kt) · [GeoProjection.kt](../app/src/main/java/com/example/georeport/domain/GeoProjection.kt) |
| Buscar incidencias por radio | `NearbySource` consulta reportes compartidos en SQLite mediante un rectángulo geográfico y un índice de latitud y longitud. Kotlin calcula la distancia con Haversine, filtra por radio y combina los resultados con los reportes propios elegibles. | [NearbySource.kt](../app/src/main/java/com/example/georeport/data/NearbySource.kt) · [GeoProjection.kt](../app/src/main/java/com/example/georeport/domain/GeoProjection.kt) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) |
| Publicar y consultar como otra cuenta | `ReportService` verifica rol, estado y coordenadas al guardar la autorización y el resumen público en SQLite. `NearbySource` consulta los campos destinados a la ficha pública y el servicio comprueba el acceso al abrirla. | [ReportsActivity.kt](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) · [ReportService.kt](../app/src/main/java/com/example/georeport/data/ReportService.kt) · [NearbySource.kt](../app/src/main/java/com/example/georeport/data/NearbySource.kt) |

La pantalla inicializa la opción de permisos y el aviso de cámara antes de activar los recursos en `onResume()`. [Incidencias cercanas en el catálogo funcional](FUNCIONALIDADES.md#incidencias-cercanas-en-realidad-aumentada)

## Persistencia y flujo de datos

| Medio | Datos y propósito |
| --- | --- |
| SQLite en Android | `georeport_reports.db`, esquema v4. `reports` conserva el reporte serializado en JSON y la referencia a la foto. `workflow`, `events` y `attempts` guardan estados, historial e intentos. `server_decisions` evita volver a aplicar decisiones ya replicadas. `report_locations` y `shared_visibility` sirven a la consulta geográfica y a la publicación local. |
| Archivos y preferencias de Android | `filesDir/report_photos` conserva la evidencia. Las preferencias privadas almacenan la copia del perfil, la sesión cifrada y la bandeja de notificaciones por cuenta. |
| PostgreSQL del servidor | `accounts`, `account_profiles`, `passwords` y `sessions` mantienen las cuentas. `moderation_reports` y `report_details` guardan reportes y evidencias, con la foto en `BYTEA`. `decisions`, `notifications`, `notification_reads`, `password_resets` y `password_reset_codes` mantienen la moderación y los avisos. `received` guarda la recepción institucional y el comprobante. |
| Adaptador Python | `database.py` utiliza `psycopg2` para PostgreSQL y admite una ruta SQLite explícita para pruebas y datos heredados. El script de migración copia la base de servidor anterior a PostgreSQL. |

1. **Crear y recuperar.** Android guarda el reporte en SQLite y la foto en archivos privados. Luego envía ambos a la API. El historial recupera los registros sincronizados y puede descargar la foto bajo demanda en otra instalación autorizada.
2. **Moderar y avisar.** El servidor guarda la decisión de aprobación o rechazo y encola el correo en la misma transacción. Android vuelve a consultar la decisión y la refleja en el seguimiento. La aprobación también queda disponible en la bandeja ciudadana.
3. **Derivar y resolver.** La API institucional registra la recepción y devuelve un comprobante. Android conserva localmente sus intentos, la canalización y la resolución. El portal consulta la recepción que conserva la API.
4. **Explorar por proximidad.** La vista de RA consulta la copia local. Puede incluir reportes propios descargados del servidor que cumplan los requisitos. Las autorizaciones de publicación para otras cuentas y sus resúmenes permanecen en la instalación donde se guardaron.

[Modelo local](../app/src/main/java/com/example/georeport/data/ReportStore.kt) · [Adaptador PostgreSQL](../institution/database.py) · [Migración de datos](../scripts/migrate_to_postgres.py)

## API y comunicación

| Rutas | Uso |
| --- | --- |
| `POST /moderation/register`, `/moderation/login`, `/moderation/password/forgot` y `/moderation/password/reset` | Registro, inicio de sesión y recuperación. |
| `GET /moderation/session`, `GET` y `POST /moderation/profile`, `POST /moderation/logout` | Consultar identidad, leer o actualizar perfil y cerrar sesión. |
| `GET` y `POST /moderation/reports`, `GET /moderation/reports/{id}/photo` | Consultar historial, sincronizar un reporte y descargar evidencia. |
| `POST /moderation/import`, `GET /moderation/reports/{id}`, `POST /moderation/reports/{id}/decision` y `/moderation/reports/{id}/retry` | Importar metadatos para moderación, consultar la decisión, decidir o reprogramar un correo fallido. |
| `GET /moderation/inbox`, `POST /moderation/inbox/{id}/read` | Consultar avisos de aprobación y registrar su lectura. |
| `GET /institutions`, `POST /reports`, `GET /reports` y `GET /reports/{comprobante}` | Consultar entidades, enviar evidencia y consultar recepciones del portal. El significado de `/reports` depende del método y de la credencial. |

Los clientes Android usan `HttpURLConnection` y `org.json`. Las operaciones protegidas envían una credencial Bearer. La URL se inyecta en `BuildConfig.INSTITUTION_URL`. La variante de desarrollo admite HTTP y se puede conectar a un servidor local mediante `adb reverse`. La variante de distribución requiere HTTPS.

[Rutas del servidor](../institution/server.py) · [Cliente de moderación](../app/src/main/java/com/example/georeport/data/ModerationClient.kt) · [Configuración de desarrollo](../README.md)

## Compilación y pruebas

| Elemento | Configuración del repositorio |
| --- | --- |
| Compilación Android | Módulo `:app`, Gradle Wrapper 9.6.0 y Android Gradle Plugin 9.4.1. `minSdk` 24, `compileSdk` 37 y `targetSdk` 37. Compatibilidad de código Java 11 y configuración del daemon de Gradle en Java 25. |
| Dependencias Android | AndroidX AppCompat 1.8.0, Core KTX 1.19.1, Material Components 1.14.0, osmdroid 6.1.20 y Google Play Services Location 21.3.0. |
| Servidor | Python 3 y bibliotecas estándar para HTTP, correo y concurrencia. `psycopg2-binary` conecta a PostgreSQL. El arranque de desarrollo usa `scripts/run_dev_server.py`. |
| Pruebas Android | JUnit 4 para reglas, geometría y filtros. `AndroidJUnitRunner` y dependencias de AndroidX Test y Espresso para pruebas instrumentadas de almacenamiento, sesiones, interfaz y flujos. |
| Pruebas del servidor | `unittest` cubre cuentas, recuperación, bandeja, recepción institucional y migración. Hay casos que utilizan SQLite y casos que se pueden ejecutar con una base PostgreSQL de pruebas. |

[Configuración del módulo](../app/build.gradle.kts) · [Catálogo de versiones](../gradle/libs.versions.toml) · [Pruebas unitarias Android](../app/src/test) · [Pruebas instrumentadas](../app/src/androidTest) · [Pruebas con PostgreSQL](POSTGRESQL.md#pruebas)
