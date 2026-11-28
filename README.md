# GeoREport

## Iniciar el servidor local

Desde la raíz del proyecto, inicia PostgreSQL y el servidor de desarrollo:

```bash
sudo systemctl start postgresql
python3 scripts/run_dev_server.py
```

Deja esa terminal abierta mientras usas la app. Abre [http://localhost:8080](http://localhost:8080) en el navegador para comprobar que el servidor responde y que el portal institucional carga. Puedes recompilar la app sin reiniciar el servidor.

Si estás configurando el proyecto en otro equipo, consulta las instrucciones para la base `georeport` y las dependencias de Python. [Configuración de PostgreSQL](docs/POSTGRESQL.md)

### Enviar correos reales desde el servidor local

Configura el remitente Gmail, su contraseña de aplicación y el secreto de recuperación antes de
iniciar el servidor. El proyecto envía los avisos de moderación y códigos de recuperación desde
tu equipo con conexión a Internet. [Configuración de Gmail SMTP](docs/ADMIN_LOGIN.md#envío-local-con-gmail)

### Probar el portal de Gestión de Riesgos

Inicia PostgreSQL como se indica arriba. Si el servidor local ya está abierto, detenlo con Ctrl+C en su terminal. Luego ejecuta el lanzador desde la raíz del proyecto.

```bash
python3 scripts/run_dev_server.py
```

En una terminal interactiva, con la configuración local predeterminada, el lanzador muestra la dirección del portal y una clave temporal. Copia la clave al navegador. Se genera una nueva cada vez que reinicias el servidor.

Si el puerto 8080 está ocupado y no encuentras la terminal anterior, ejecuta `ss -ltnp 'sport = :8080'` para identificar el proceso que lo usa. Android debug se conecta a ese puerto en la configuración predeterminada.

Si ya configuraste `GEOREPORT_PORTAL_TOKENS` o `GEOREPORT_RISK_PORTAL_KEY`, usa tu clave existente. Para `GEOREPORT_PORTAL_TOKENS`, la entrada debe llamarse `riesgos-demo`.

La clave se escribe en el navegador, al abrir la bandeja de la institución. Para derivar desde Android basta con la sesión de administrador y seleccionar y confirmar la entidad.

1. Como ciudadano, registra una incidencia de **Inundaciones** con una fotografía, una descripción y un punto en el mapa. Comprueba que se haya sincronizado.
2. Como administrador, abre el reporte en **Reportes**, pulsa **Iniciar revisión** y luego **Aprobar reporte**.
3. En el detalle aprobado, pulsa **Enviar a institución**, elige **Gestión de Riesgos** y confirma. GeoREport muestra el comprobante cuando recibe la confirmación de la entidad.
4. Abre el [portal local de Gestión de Riesgos](http://localhost:8080/gestion-de-riesgos/) en el navegador, entra con la clave configurada y selecciona el reporte. Si la bandeja ya estaba abierta, pulsa **Actualizar**. El detalle muestra la fotografía, la descripción, las coordenadas, la fecha y el comprobante.

Gestión de Riesgos también admite deslizamientos, árboles o ramas peligrosas, cables o postes dañados y obstáculos en vías o aceras. La aprobación habilita la derivación. El portal recibe el reporte cuando el administrador confirma el envío a esa entidad.

Para descargar el registro de atención, abre **Documentos** en la barra inferior del administrador, pulsa **Descargar registro mensual** y guarda el archivo CSV desde el selector de Android. Incluye una fila por reporte aprobado, descartado, derivado o resuelto durante los últimos 30 días, según el historial disponible en la app.

Para guardar el registro en PDF, abre **Documentos** y pulsa **Emitir documento PDF**. Elige **Todos los reportes**, **Atendidos**, **Aceptados**, **Rechazados** o **No atendidos**. Puedes limitar el período a los últimos 30 días. Pulsa **Guardar PDF** y elige la ubicación en Android.

El grupo **Atendidos** reúne los aceptados y rechazados. **Aceptados** incluye aprobados, derivados y resueltos. **No atendidos** incluye enviados y en revisión. El período usa la última atención cuando existe y la fecha de registro para los demás. El PDF se genera con el historial disponible en la app.

## Ejecutar la app desde Android Studio

1. Selecciona la variante `debug`.
2. Abre el emulador o conecta el teléfono por USB con la depuración USB activada.
3. En otra terminal, redirige el puerto del dispositivo al servidor local:

   ```bash
   ~/Android/Sdk/platform-tools/adb reverse tcp:8080 tcp:8080
   ```

   Si tu SDK está en otra ruta, usa el `adb` de su carpeta `platform-tools`. Si hay varios dispositivos conectados, ejecuta `adb devices` para ver sus identificadores y agrega `-s SERIAL` antes de `reverse`.

4. Selecciona el mismo dispositivo en Android Studio y pulsa **Run ▶**.

La configuración `debug` apunta a `http://127.0.0.1:8080`. Repite `adb reverse` si reconectas el teléfono o reinicias el emulador. [Configuración de Gradle](gradle.properties)

## Compilar en release

Usa la URL HTTPS del servidor que deba consumir la app y reemplaza `https://tu-servidor` por esa URL:

```bash
./gradlew :app:assembleRelease -PinstitutionReleaseUrl=https://tu-servidor
```
