# Funcionalidades de GeoREport

GeoREport permite registrar incidencias urbanas con una fotografía, consultar su avance y gestionar su revisión desde Android. El administrador puede derivar los reportes aprobados a una entidad de demostración. El portal web permite a esa entidad consultar los reportes que recibió.

## Acceso y cuenta

| Funcionalidad | Descripción |
| --- | --- |
| Bienvenida | **Comenzar** abre el registro y **Ya tengo una cuenta** abre el inicio de sesión. Si el dispositivo conserva una sesión vigente, la app abre la pantalla correspondiente al rol. |
| Registro ciudadano | Se crea una cuenta con nombre completo, correo, celular, contraseña y confirmación. El formulario valida el correo, un celular con al menos siete dígitos y una contraseña de al menos seis caracteres. El servidor rechaza correos ya registrados. Al terminar, el correo queda precargado en el inicio de sesión. |
| Inicio de sesión por rol | El servidor verifica el correo y la contraseña y determina el rol. El ciudadano entra a **Inicio** y el administrador a **Reportes**. El operador del servidor habilita las cuentas administrativas. |
| Recuperación de contraseña | Desde **¿Olvidaste tu contraseña?**, se puede solicitar un código por correo o introducir uno ya recibido. El código tiene ocho dígitos, vence a los diez minutos y admite hasta cinco intentos. El usuario confirma la nueva contraseña y vuelve a iniciar sesión. El cambio revoca las sesiones anteriores. El flujo requiere que el servidor tenga configurado el correo. |
| Consultar y editar el perfil | **Cuenta** muestra nombre, rol, correo y celular. **Editar perfil** permite cambiar el nombre y el celular. El correo se muestra en modo de lectura. Al abandonar una edición administrativa con cambios pendientes, la app pide confirmar si se desean descartar. |
| Cerrar sesión | La app pide confirmación, retira la credencial guardada e intenta revocar la sesión en el servidor. Los reportes guardados siguen disponibles al volver a entrar con la cuenta correspondiente. |

[Inicio de sesión y recuperación](../app/src/main/java/com/example/georeport/ui/auth/LoginActivity.kt) · [Perfil](../app/src/main/java/com/example/georeport/ui/profile/ProfileActivity.kt) · [Configuración de cuentas y correo](ADMIN_LOGIN.md)

## Inicio y registro de incidencias

| Funcionalidad | Descripción |
| --- | --- |
| Inicio ciudadano | Reúne los accesos a **Reportar incidencia**, **Mis reportes**, **Cuenta**, la vista de incidencias cercanas y la campana de notificaciones. El mapa permite consultar la ubicación del teléfono si Android concede el permiso. |
| Capturar evidencia | Permite tomar una foto con la cámara o seleccionar una imagen del dispositivo. La app muestra una vista previa y permite reemplazar o quitar la imagen antes de guardar. La fotografía es obligatoria y el archivo que se incorpora tiene un límite de 20 MiB. |
| Clasificar la incidencia | Permite elegir una categoría obligatoria del catálogo mediante un desplegable. Hay accesos rápidos para categorías frecuentes. Los reportes anteriores conservan sus categorías históricas. |
| Ubicar la incidencia | El mapa de OpenStreetMap permite consultar la posición del teléfono, centrar la vista y colocar o mover el marcador del incidente. La app intenta obtener una dirección a partir de las coordenadas. La referencia se puede corregir a mano y el punto se guarda como ubicación aproximada. |
| Añadir una descripción | Permite indicar qué ocurrió y aportar una referencia escrita del lugar. El formulario admite guardar un reporte con la descripción en blanco o sin coordenadas. La derivación institucional requiere ambos datos y una foto disponible. |
| Revisar antes de enviar | El formulario avanza por **Capturar**, **Revisar** y **Enviar**. Antes de guardar muestra un resumen con la foto, la categoría, la ubicación y la descripción si se escribió. |
| Guardar y sincronizar | Al confirmar, se crea un reporte **Enviado** con una referencia visible del tipo `GR-12345`. La app primero lo guarda en el dispositivo y después intenta sincronizarlo. El mensaje indica si llegó al servidor o quedó pendiente de sincronización. Desde **Mis reportes** se puede reintentar con el mismo registro. |

### Categorías disponibles

- Baches y daños en la calzada, aceras dañadas, señalización vial dañada, semáforos averiados y obstáculos en vías o aceras.
- Alumbrado público averiado, cables caídos o postes dañados y daños en parques o mobiliario público.
- Basura acumulada, contenedores dañados o desbordados y vertidos o contaminación.
- Fugas de agua, alcantarillas obstruidas o sin tapa e inundaciones.
- Deslizamientos o derrumbes, árboles caídos o ramas peligrosas y otros.

[Formulario ciudadano](../app/src/main/java/com/example/georeport/ui/home/HomeActivity.kt) · [Catálogo de categorías](../app/src/main/java/com/example/georeport/domain/IncidentTypes.kt) · [Almacenamiento de fotografías](../app/src/main/java/com/example/georeport/data/PhotoStorage.kt)

## Historial y notificaciones del ciudadano

- **Mis reportes.** Muestra los reportes de la cuenta con la categoría, la fecha, una vista previa de la evidencia y el estado. Las pestañas **Todos**, **En curso** y **Cerrados** ayudan a localizar los casos. Los rechazados y resueltos aparecen en **Cerrados**.
- **Detalle y seguimiento.** Permite consultar la referencia, la descripción, la fotografía ampliada si está disponible, la ubicación y los cambios de estado con sus fechas y notas. Si se confirmó una derivación en ese dispositivo, muestra la entidad, el comprobante y la fecha de recepción. Si el reporte fue rechazado, el seguimiento muestra el motivo de la decisión.
- **Actualización del historial.** Al abrir la lista o pulsar **Actualizar / Reintentar**, la app intenta recuperar los reportes y decisiones del servidor y enviar los reportes locales pendientes de la cuenta. En caso de error, muestra los datos que tiene guardados y avisa que la sincronización está pendiente. El menú también ofrece **Sincronizar reportes** y **Conectar servidor**, opción que acepta una credencial personal de una cuenta provisionada.
- **Bandeja de notificaciones.** La campana de Inicio indica cuántos avisos de aprobación están sin leer. Al tocar un aviso, se marca como leído. Si falla la conexión, la app conserva los avisos descargados y reintenta registrar la lectura en el servidor al actualizar.
- **Aviso en el teléfono.** Cuando el administrador aprueba un reporte, Android puede mostrar una notificación que abre la campana de avisos. El primer acceso a Inicio ofrece el permiso de notificaciones en Android 13 o posterior. Con una sesión ciudadana vigente, la app consulta en segundo plano aproximadamente cada 15 minutos. Android puede retrasar la consulta según la conectividad y la batería.
- **Correo de moderación.** La aprobación y el rechazo generan un correo para el remitente si el servicio de correo está configurado. El mensaje de rechazo incluye el motivo. La campana de Android muestra avisos de aprobación.

[Pantalla de reportes y seguimiento](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) · [Bandeja y correo en el servidor](../institution/moderation.py)

## Búsqueda y filtros de reportes

La búsqueda está disponible en **Mis reportes**, **Reportes** y **Envíos**. Busca por texto de la descripción, la ubicación, la categoría, el código, la referencia interna, el estado, la entidad y el comprobante cuando esos datos están disponibles. Admite búsquedas sin tildes e ignora las mayúsculas.

El panel **Filtros** permite elegir estado, categoría y fecha de creación. La fecha admite cualquier fecha, los últimos 7 días o los últimos 30 días. Los resultados pueden ordenarse del más reciente al más antiguo o al revés. Se pueden quitar filtros individuales o limpiar la selección completa. Cuando hay más resultados de los que muestra la primera página, la lista permite cargar más.

[Lógica de búsqueda](../app/src/main/java/com/example/georeport/ui/reports/ReportFilters.kt) · [Panel de filtros](../app/src/main/java/com/example/georeport/ui/reports/ReportFiltersSheet.kt)

## Administración de reportes

| Funcionalidad | Descripción |
| --- | --- |
| Bandeja administrativa | Muestra los reportes disponibles para revisión y el total de pendientes. Incluye las pestañas **Pendientes**, **Aprobados**, **Descartados** y **Todos**. |
| Iniciar revisión | Pasa un reporte de **Enviado** a **En revisión** y registra el cambio. El administrador puede consultar el remitente, la fotografía, la descripción, el punto del mapa y el historial. |
| Comparar posibles duplicados | Muestra otros reportes de la misma categoría que siguen en el historial sin descarte. Los ordena por distancia, cuando hay coordenadas, y luego por cercanía de fecha. La comparación presenta código, lugar, fecha y evidencia de ambos reportes. El administrador toma la decisión y puede añadir la referencia del reporte comparado al motivo de descarte. |
| Aprobar reporte | Registra la decisión en el servidor. El reporte queda listo para derivarse y se genera un aviso de aprobación en la bandeja del ciudadano y una solicitud de correo. |
| Descartar reporte | Exige un motivo antes de confirmar. El reporte se conserva en el historial como rechazado o descartado y se genera una solicitud de correo con el motivo. |
| Descargar registro mensual | Desde **Documentos**, en la barra inferior, guarda un CSV con una fila por reporte aprobado, descartado, derivado o resuelto en los últimos 30 días. Incluye código, categoría, fecha del reporte, última atención, estado, entidad y comprobante cuando existen. |
| Emitir documento PDF | Desde **Documentos**, exporta el registro completo o filtrado por atendidos, aceptados, rechazados o no atendidos. Ofrece todo el historial o los últimos 30 días. Android permite elegir dónde guardar el documento, que incluye un resumen y una tabla paginada. |
| Autorizar publicación en realidad aumentada | El administrador puede compartir un reporte aprobado o canalizado con otras cuentas de la misma instalación si tiene coordenadas válidas. Escribe un resumen público de hasta 1000 caracteres y puede editarlo o retirar la autorización. |

[Pantalla de gestión](../app/src/main/java/com/example/georeport/ui/reports/ReportsActivity.kt) · [Reglas de transición](../app/src/main/java/com/example/georeport/domain/ReportPolicy.kt) · [Moderación y notificaciones](../institution/moderation.py)

## Derivación y seguimiento institucional

- **Bandeja de Envíos.** Agrupa los reportes aprobados, canalizados y resueltos. Permite ver todos, los entregados y aquellos con un intento de recepción sin confirmar. El detalle muestra la entidad y el historial de intentos cuando existen.
- **Selección de la entidad.** Desde un reporte aprobado, **Enviar a institución** abre la lista de destinos del panel. Para envíos nuevos, la lista muestra **Gestión de Riesgos** si el portal está conectado. Admite inundaciones, deslizamientos, árboles o ramas peligrosas, cables o postes dañados y obstáculos en vías o aceras.
- **Envío de evidencia.** La entidad recibe la referencia, la categoría, la descripción, las coordenadas, la fecha y una copia JPEG de la fotografía sin metadatos EXIF. La solicitud omite los campos de identidad y contacto del remitente. Para enviar se requieren coordenadas, una descripción y una fotografía disponible.
- **Comprobante y reintento.** La recepción confirmada devuelve un comprobante y la fecha de recepción. En ese momento el reporte pasa a **Canalizado**, llamado **Derivado** en la administración. Si la recepción queda sin confirmar, el reporte sigue aprobado. El reintento conserva el primer destinatario y permite recuperar el mismo comprobante si la entidad ya recibió ese envío.
- **Resolución.** Después de la recepción, el administrador puede confirmar que la incidencia se solucionó y marcar el reporte como **Resuelto**. El cambio se registra en el seguimiento.

| Estado | Significado |
| --- | --- |
| Enviado | Se guardó el reporte ciudadano. El mensaje de confirmación indica si se sincronizó o quedó pendiente. |
| En revisión | Un administrador inició la evaluación. |
| Aprobado | El administrador validó el reporte y puede derivarlo. |
| Rechazado o descartado | El administrador cerró la revisión con un motivo de rechazo. |
| Canalizado o derivado | La entidad simulada confirmó que recibió el reporte. |
| Resuelto | El administrador registró la solución después de la derivación. |

[Cliente de recepción institucional](../app/src/main/java/com/example/georeport/data/InstitutionClient.kt) · [Registro de envíos y estados](../app/src/main/java/com/example/georeport/data/ReportService.kt)

## Incidencias cercanas en realidad aumentada

**Incidencias cercanas** se puede abrir desde Inicio o desde la consulta de reportes. Su diseño usa la cámara trasera para superponer marcadores de reportes geolocalizados. Calcula el rumbo a partir de la ubicación del teléfono y de su orientación. La distancia y el rumbo son aproximados. Los marcadores representan coordenadas registradas y la cámara sirve como fondo de la vista.

| Funcionalidad | Descripción |
| --- | --- |
| Consulta por distancia | Permite elegir 100, 500 o 1000 metros. El radio inicial es de 500 metros y se consultan hasta 20 resultados ordenados por distancia. El botón **Actualizar** vuelve a consultar. También se actualiza con el desplazamiento y periódicamente mientras la pantalla está abierta. |
| Marcadores y detalle | Los marcadores muestran la categoría y la distancia aproximada. Si varios se superponen, se pueden elegir desde el grupo. La ficha muestra la descripción o el resumen público, la fecha y el estado. Al abrirla, la app comprueba de nuevo si el reporte sigue disponible. |
| Selección manual | Permite abrir una lista si falta cámara u orientación o si la ubicación tiene precisión insuficiente para dibujar marcadores. Los marcadores requieren una lectura de hasta 60 segundos con precisión estimada de 50 metros o mejor. La consulta por radio para la lista acepta hasta 500 metros de precisión estimada. Si no hay resultados por radio, la selección manual puede ofrecer los reportes compartidos de la instalación sin una distancia en la lista. |
| Visibilidad por cuenta | El ciudadano puede consultar sus propios reportes aprobados o canalizados si tienen coordenadas válidas. Para ver reportes ajenos, se necesita autorización local y un resumen público independiente. La ficha compartida muestra la categoría, el resumen y los datos geográficos del reporte, con la fotografía y los datos de contacto reservados para el detalle privado. Los reportes resueltos dejan de aparecer. |

Si falta algún permiso, el menú muestra **Permisos** para volver a solicitarlo o abrir los ajustes. Si la cámara está pendiente o no está disponible, la vista muestra un aviso y permite acceder a la selección manual. [Pantalla de incidencias cercanas](../app/src/main/java/com/example/georeport/ui/ar/NearbyActivity.kt) · [Consulta geográfica y visibilidad](../app/src/main/java/com/example/georeport/data/ReportService.kt)

## Portal web de la institución simulada

- **Acceso por entidad.** Cada entidad de demostración entra con su propia clave. El servidor restringe la bandeja y el detalle al destinatario correspondiente.
- **Portal de Gestión de Riesgos.** Tiene una dirección propia en `/gestion-de-riesgos/`. Su bandeja muestra los reportes aprobados que se derivaron a esa entidad y se confirmaron mediante un comprobante. [Configuración y recorrido](../README.md#probar-el-portal-de-gestión-de-riesgos)
- **Bandeja de recepción.** Lista los reportes recibidos con categoría, fecha de recepción y comprobante. **Actualizar** recarga la lista.
- **Detalle de recepción.** Muestra la copia de la evidencia, la descripción, las coordenadas, la fecha del reporte y el comprobante. La función del portal es consultar la recepción. La revisión, la aprobación y la resolución se gestionan desde Android.
- **Cerrar sesión del portal.** Quita la clave de la memoria del navegador y limpia la lista y la vista de detalle.
- **Restablecimiento web de contraseñas.** El servidor conserva una página independiente para los enlaces de recuperación emitidos por versiones anteriores que aún sean válidos. Las nuevas solicitudes de Android envían un código que se introduce en la app.

[Portal de recepción](../institution/portal/portal.js) · [Restablecimiento web](../institution/portal/reset-password.js) · [API institucional](../institution/server.py)

## Datos disponibles al cambiar de dispositivo

| Datos | Disponibilidad |
| --- | --- |
| Cuenta, perfil, reportes sincronizados, fotografías y decisiones de aprobación o rechazo | Se almacenan en el servidor. Otra instalación conectada al mismo servidor puede recuperarlos con una cuenta autorizada. |
| Reportes pendientes de sincronización | Permanecen en el dispositivo donde se guardaron hasta que la cuenta ciudadana vuelva a sincronizarlos. |
| Inicio de revisión, canalización, resolución, comprobante mostrado en Android e historial de intentos | Android los guarda en su base SQLite local. El portal conserva su propio comprobante de recepción en el servidor. El historial de moderación que Android descarga incluye las decisiones de aprobación o rechazo. |
| Resumen público y autorización para otras cuentas en realidad aumentada | Se guardan en SQLite en la instalación que autorizó la publicación. La consulta por distancia utiliza los reportes que están disponibles en esa instalación, incluidos los que ya se descargaron del servidor. |
| Lectura de notificaciones | La app actualiza el contador en el dispositivo y sincroniza con el servidor qué avisos se leyeron cuando hay conexión. |

[Sincronización y almacenamiento local](../app/src/main/java/com/example/georeport/data/ReportService.kt) · [Persistencia en PostgreSQL](POSTGRESQL.md)
