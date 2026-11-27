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
