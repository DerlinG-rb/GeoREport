# Mejoras de interfaz de GeoReport

## Alcance

Implementación Android nativa en Kotlin/XML con la skill UI/UX Pro Max. Paleta azul institucional, superficies claras, tipografía del sistema sin descargas, botones con jerarquía visual y objetivos táctiles de al menos 48 dp. Se conserva el tema claro también cuando Android está en modo nocturno.

La migración utiliza la dependencia Material existente y los [temas oficiales de Material 3](https://github.com/material-components/material-components-android/blob/master/docs/getting-started.md). No se añadieron dependencias ni se modificaron los servicios, políticas, modelos o almacenamiento.

## Pantallas y archivos

Todos los archivos de interfaz Kotlin están bajo `app/src/main/java/com/example/georeport/ui/`.

| Pantalla / componente | Archivos | Cambios |
| --- | --- | --- |
| Inicio de sesión | `auth/LoginActivity.kt`, `app/src/main/res/layout/activity_login.xml` | Tarjeta Material 3, enlaces accesibles y adaptables, confirmación del registro en la pantalla de destino, eliminación del aviso redundante de acceso correcto. |
| Registro | `auth/RegisterActivity.kt`, `app/src/main/res/layout/activity_register.xml` | Formulario y botones uniformes, navegación de 48 dp, errores con Snackbar. |
| Nuevo reporte / mapa | `home/HomeActivity.kt`, `app/src/main/res/layout/activity_home.xml` | Tarjetas, botones secundarios, campos de 16 sp, notificaciones consistentes y eliminación del aviso GPS redundante. Corrección de la llave faltante en el `companion object cod` preexistente. |
| Historial, administración y detalle | `reports/ReportsActivity.kt` | Barra de navegación con menú, tarjetas de resultados, contador, estado vacío, filtros locales, búsqueda con espera de 250 ms, carga progresiva de 20 resultados, formularios de diálogo Material, confirmación para cerrar sesión, navegación de detalle al listado. |
| Filtros de presentación | `reports/ReportFilters.kt` (nuevo) | Combina texto, estado, categoría y orden cronológico. Búsqueda sin distinción de mayúsculas ni acentos, por palabras, descripción, ubicación, categoría, estado, número y referencia. Opera únicamente sobre los resultados autorizados del servicio existente. |
| Incidencias cercanas / RA | `ar/NearbyActivity.kt` | Barra de navegación, chips de radio con área táctil accesible, controles secundarios y vista previa más compacta en horizontal. Conserva los límites, permisos, sensores y consulta existentes. |
| Componentes compartidos | `common/VisualStyle.kt`, `common/Feedback.kt` (nuevo), `common/ScreenLayout.kt` | Botones secundarios reutilizables, Snackbar con cierre y texto multilínea e iconos oscuros en las barras del sistema para el tema claro. |
| Tema | `app/src/main/res/values/themes.xml`, `values-night/themes.xml`, `values/styles.xml`, `values/colors.xml` | Material 3, paleta y estilos compartidos. |
| Pruebas de filtros | `app/src/test/java/com/example/georeport/ui/reports/ReportFiltersTest.kt` (nuevo) | Acentos, mayúsculas, palabras múltiples, filtros combinados, ambas ordenaciones, referencias, lista vacía y conservación de la lista original. |
| Pruebas de interfaz | `app/src/androidTest/java/com/example/georeport/UiLayoutInstrumentedTest.kt` (nuevo) | Inflado y medición de XML reales a 320 dp, 360 dp con texto al 200 % y 800 dp; tamaños táctiles; imágenes para revisión. |

## Verificación

Comando Android equivalente a análisis y pruebas Flutter, con compilación e instrumentación adicionales:

```powershell
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:connectedDebugAndroidTest --max-workers=2 --console=plain
```

Los reportes se generan en `app/build/reports/`. Las pruebas de geometría y flujo existentes permanecen sin cambios. La prueba de layouts no verifica por sí sola cámara física, precisión GPS ni servicios externos.

Resultados del 9 de noviembre de 2026:

- Compilación debug correcta; APK en `app/build/outputs/apk/debug/app-debug.apk`.
- 14 pruebas unitarias correctas, incluidas 4 pruebas nuevas de filtros.
- 14 pruebas instrumentadas correctas en Pixel 4 / Android 10, repetidas sobre la compilación final mediante `adb shell am instrument -w com.example.georeport.test/androidx.test.runner.AndroidJUnitRunner`.
- Android Lint: 0 errores y 78 advertencias (incluye recursos sin uso, textos sin extraer, versiones de dependencias y observaciones del código existente).
- `git diff --check` correcto. Sin cambios en `data/`, `domain/` ni dependencias.
- Revisadas las capturas de inicio de sesión, formulario de reporte y registro con texto grande. Las imágenes de layouts aislados son auxiliares; la pantalla de inicio de sesión también se verificó ejecutando la actividad en el emulador.

## Ajuste Material 3 del 23 de noviembre de 2026

Se centralizan estilos de barras, tarjetas y botones y se usa la escala tipográfica
Material 3 en las pantallas XML y en los componentes creados desde Kotlin.
El inicio conserva GeoREport arriba a la izquierda; el perfil muestra únicamente
un icono y el nombre pequeño debajo, con etiqueta accesible que incluye el nombre
completo. La campana conserva el contador y sus funciones existentes.

El perfil utiliza una barra Material y un formulario con campos delineados, ayuda
para el correo de solo lectura, errores dentro del campo y acciones de guardar y
cerrar sesión con distinta jerarquía. La navegación de reportes permanece visible
al desplazar el contenido. En RA se uniforman los textos y espacios de controles
y se centra Actualizar en un área táctil de 48 dp. Las políticas, datos, servicios
y permisos se conservan.

## Sistema visual de las 19 referencias

Se conserva Android nativo con Kotlin, XML, View Binding y los componentes Material
instalados. Las actividades llaman a los servicios existentes. La API Python verifica
las credenciales y el rol del servidor PostgreSQL, también para las decisiones
administrativas. El historial completo y las fotografías privadas siguen en Android.

| Referencias | Superficie en Android |
| --- | --- |
| 01, 02, 03 | Bienvenida, inicio de sesión y registro |
| 04 | Inicio y accesos a reportes, cuenta, campana y RA |
| 05, 06, 07 | Captura, revisión y confirmación en HomeActivity |
| 08, 09 | Historial y seguimiento en ReportsActivity |
| 10, 11 | Perfil ciudadano y vista de realidad aumentada |
| 12, 13 | Bandeja y panel de filtros |
| 14, 15, 16 | Revisión, comparación manual y confirmación de descarte |
| 17, 18, 19 | Derivación y seguimiento, envíos y perfil administrativo |

La paleta, la escala Roboto y las dimensiones están en `res/values/colors.xml`,
`type.xml`, `dimens.xml` y `styles.xml`. `MockupLayout.kt` reúne marca,
tarjetas y navegación. `VisualStyle.kt` aplica tipografía, formas, botones y
etiquetas de estado. `ScreenLayout.kt` calcula el espacio útil de la ventana.
La prueba instrumentada mide los formularios con 360, 390 y 412 dp, texto al
200 % y ancho de tableta.

La lista presenta resultados por páginas y descarta las miniaturas cuando salen
del área visible. La APK incluye la marca, el icono optimizado y la ilustración
de bienvenida como recursos separados. Las 19 referencias completas quedan en
`Iconos/`. Release habilita el optimizador de Android para código y recursos.

La confirmación distingue la referencia registrada en el servidor del guardado
local pendiente de sincronización. La entrega institucional conserva el flujo
de aprobación y comprobante. Los elementos de las referencias que dependen de
servicios ausentes, como la sugerencia de IA y el cambio de contraseña, se omiten.
