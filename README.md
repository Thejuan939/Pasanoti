# NotiRelay

[![Descargar APK](https://img.shields.io/badge/Descargar-APK-brightgreen?logo=android&logoColor=white)](https://github.com/Thejuan939/Pasanoti/releases/download/latest/NotiRelay-debug.apk)
[![Build APK](https://github.com/Thejuan939/Pasanoti/actions/workflows/build-apk.yml/badge.svg?branch=main)](https://github.com/Thejuan939/Pasanoti/actions/workflows/build-apk.yml)

App Android (Kotlin) que **reenvía las notificaciones de un celular a otro por la red WiFi local**, con descubrimiento automático de dispositivos (no hay que escribir IPs).

> **📥 Descarga directa del APK:** [NotiRelay-debug.apk](https://github.com/Thejuan939/Pasanoti/releases/download/latest/NotiRelay-debug.apk) — instálalo en los dos celulares (permite "orígenes desconocidos"). El enlace sirve siempre la última versión compilada desde `main`.

Un mismo APK hace los dos roles:

- **Receptor** — muestra en este celular las notificaciones que le llegan del otro.
- **Emisor** — captura las notificaciones de este celular y las envía al receptor.

Transportes disponibles:

- **WiFi** (red local, descubrimiento automático con NSD).
- **Bluetooth** clásico (RFCOMM) entre dispositivos emparejados.

Funciones extra:

- **Filtro de apps** (lado emisor): elige qué apps reenviar.
- **Historial** (lado receptor): últimas 200 notificaciones recibidas.
- **Acciones remotas**: las acciones de la notificación (p. ej. "Responder",
  "Marcar como leído") aparecen como botones en el receptor y se ejecutan de
  vuelta en el emisor, incluida la **respuesta con texto** (RemoteInput).

## Cómo funciona

```
┌─────────────────────────┐              ┌─────────────────────────┐
│   Celular A (EMISOR)     │              │  Celular B (RECEPTOR)    │
│                          │   WiFi local │                          │
│ NotificationListener     │   (NSD +     │  ServerSocket + NSD      │
│  Service  ───────────────┼── sockets ──>┼──> re-publica como       │
│  captura notificaciones  │   TCP/JSON)  │    notificación local     │
└─────────────────────────┘              └─────────────────────────┘
```

- El **receptor** abre un socket TCP en un puerto libre y lo anuncia por **NSD**
  (Network Service Discovery / mDNS) con el tipo `_notirelay._tcp.`.
- El **emisor** descubre automáticamente al receptor en la misma red, se conecta y
  le envía cada notificación como una línea JSON.
- La capa de transporte está detrás de la interfaz [`Transport`](app/src/main/java/com/example/notirelay/transport/Transport.kt),
  con dos implementaciones: `WifiTransport` (NSD + TCP) y `BluetoothTransport` (RFCOMM).

### Transporte Bluetooth

- Usa Bluetooth **clásico RFCOMM** (sockets de flujo), con un UUID de servicio fijo.
- Los dos celulares deben estar **emparejados** antes en los Ajustes de Bluetooth.
- El receptor publica el servicio y espera; el emisor recorre los dispositivos
  emparejados hasta encontrar el que acepta el UUID de NotiRelay.
- En Android 12+ pide los permisos **BLUETOOTH_CONNECT / BLUETOOTH_SCAN** al iniciar.

### Filtro de apps (emisor)

Botón **"Filtrar apps a reenviar"** → lista de apps instaladas con casillas.
Marca las que quieras reenviar. Si no marcas ninguna, se reenvían **todas**.
La selección se guarda en el dispositivo.

### Historial (receptor)

Botón **"Ver historial recibido"** → lista de las últimas 200 notificaciones
recibidas (app, título, texto, hora y dispositivo origen), con botón para limpiarlo.

### Acciones remotas

Cuando una notificación del emisor tiene acciones (responder, marcar como leído,
etc.), el receptor las muestra como botones en la notificación espejo:

1. El emisor envía el **texto de cada botón y su índice** (el `PendingIntent` real
   no viaja: pertenece al sistema del emisor).
2. Al pulsar un botón en el receptor, este manda al emisor una petición
   "ejecuta la acción N de la notificación X" por el mismo canal (ahora **bidireccional**).
3. El emisor dispara el `PendingIntent` correspondiente en su propio sistema.
4. Para acciones de **respuesta con texto** (RemoteInput), el receptor abre un
   campo de texto; lo escrito se envía al emisor, que responde por ti.

El canal bidireccional funciona igual sobre WiFi y Bluetooth. El emisor debe
seguir en ejecución (su servicio en primer plano lo mantiene activo) para poder
ejecutar las acciones.

## Requisitos de uso

1. Los dos celulares deben estar en la **misma red WiFi** (y la red no debe tener
   *AP isolation* activado, que bloquea la comunicación entre dispositivos).
2. En el celular **Emisor**, conceder el **acceso a notificaciones**:
   la app abre *Ajustes → Acceso a notificaciones* con el botón correspondiente.
3. En Android 13+ aceptar el permiso de **mostrar notificaciones** (se pide al iniciar).

### Pasos

1. En el **Celular B**: abre la app, elige **Receptor**, pulsa **Iniciar**.
   Verás "📡 Esperando al emisor…".
2. En el **Celular A**: abre la app, elige **Emisor**, concede el acceso a
   notificaciones, pulsa **Iniciar**. Se conectará solo y mostrará "✅ Conectado".
3. Cualquier notificación nueva del Celular A aparecerá en el Celular B.

## Compilar el APK (sin entorno local)

Este repo incluye un workflow de **GitHub Actions** que compila el APK automáticamente:

1. Sube el proyecto a un repositorio de GitHub.
2. Ve a la pestaña **Actions** → workflow **Build APK** (se ejecuta en cada push;
   también se puede lanzar a mano con *Run workflow*).
3. Cuando termine, descarga el artefacto **`notirelay-debug-apk`**.
4. Descomprímelo e instala el `.apk` en los dos celulares
   (hay que permitir "instalar apps de orígenes desconocidos").

## Compilar localmente (opcional)

Con Android Studio o el SDK instalado:

```bash
./gradlew assembleDebug
# APK en: app/build/outputs/apk/debug/app-debug.apk
```

## Limitaciones conocidas

- El reenvío transmite **título y texto** de la notificación (no imágenes, acciones
  ni respuestas rápidas).
- Se ignoran las notificaciones "en curso" (`isOngoing`) para reducir ruido; esto se
  puede ajustar en `NotiListenerService`.
- iOS no es compatible: Apple no permite leer/reenviar notificaciones de otras apps.

## Estructura

```
app/src/main/java/com/example/notirelay/
├── core/
│   ├── RelayManager.kt           Coordina transporte, rol, estado y enrutado de mensajes
│   ├── Prefs.kt                  Tipo de transporte y filtro de apps (SharedPreferences)
│   ├── HistoryStore.kt           Historial de notificaciones recibidas (máx 200)
│   ├── ActiveNotifications.kt    Notificaciones activas del emisor (para ejecutar acciones)
│   └── ActionExecutor.kt         Dispara el PendingIntent de una acción en el emisor
├── model/
│   ├── NotificationPayload.kt    Notificación + sus acciones (modelo serializable)
│   └── Envelope.kt               Sobre del protocolo bidireccional (notificación / acción)
├── service/
│   ├── NotiListenerService.kt    Captura notificaciones del sistema (emisor) + filtro
│   ├── RelayForegroundService.kt Mantiene la conexión, re-publica con botones y guarda historial
│   └── ActionReceiver.kt         Recibe los taps de acción en el receptor
├── transport/
│   ├── Transport.kt              Interfaz de transporte bidireccional (abstracción)
│   ├── WifiTransport.kt          Implementación WiFi (NSD + sockets TCP)
│   └── BluetoothTransport.kt     Implementación Bluetooth (RFCOMM)
└── ui/
    ├── MainActivity.kt           Selector de rol/transporte, estado y permisos
    ├── AppFilterActivity.kt      Elegir qué apps reenviar (emisor)
    └── HistoryActivity.kt        Ver/limpiar historial recibido (receptor)
```
