# Especificación Técnica — Módulo BLE GlucoQuick GD50 (`nivela-mobile`)

> **Estado:** Implementado y validado en hardware físico (GlucoQuick GD50) — rama `feat/ble-gd50`

## 1. Objetivo y alcance
Integrar la lectura automática de glucometrías por Bluetooth Low Energy (BLE) desde el glucómetro **GlucoQuick GD50** (fabricado por TaiDoc, referencia interna TD-4286) dentro de la app Android existente, persistiendo los datos en la base de datos local (Room) sin alterar ni romper las pantallas de interfaz ya construidas.

**Restricciones clave implementadas:**
- **Separación modular (RNF-07):** Transporte BLE en `com.nivela.app.ble` (`Gd50Scanner`, `Gd50BleManager`, `Gd50SyncCoordinator`, `BleSyncState`) y protocolo/parseo en `com.nivela.app.ble.protocol` (`GattUuids`, `RacpProtocol`, `SfloatDecoder`, `Gd50PacketParser`, `EarlyStopTracker`) en **Kotlin puro** (sin dependencias de `android.*`), validado con pruebas unitarias JUnit.
- **Integración mínima en UI:** Conectado únicamente a través de `Gd50SyncCoordinator` (`StateFlow<BleSyncState>`) y `GlucoseReadingRepository` en el panel de sincronización y el listado de lecturas.
- **Offline-first:** Todo se persiste localmente en Room (`NivelaDatabase` v2). Sin llamadas a APIs externas.
- **Privacidad (RNF-04):** `Gd50BleManager.log(...)` desactivado (`Unit`); no se registran valores de glucosa, fechas personales ni payloads BLE en Logcat.

---

## 2. Perfil GATT del GlucoQuick GD50 (Validado con hardware real)

- **Nombre BLE anunciado:** `GLUCOQUICK GD50`
- **MAC de referencia (pruebas):** `C0:26:DA:3E:FF:65`
- **Capacidad interna:** Hasta 450 mediciones.
- **Timeout de inactividad:** ~60 segundos (`Error 8: GATT CONN TIMEOUT`). El flujo desde la conexión hasta el envío del comando RACP se ejecuta automáticamente sin esperar interacción del usuario.
- **Reloj del equipo:** NO expone `Current Time Service (0x1805)`. No se intenta escribir la hora al glucómetro.

| Elemento | UUID | Propiedades | Uso |
| :--- | :--- | :--- | :--- |
| **Glucose Service** | `00001808-0000-1000-8000-00805f9b34fb` (`0x1808`) | Primary Service | Servicio principal de glucosa. |
| **Glucose Measurement** | `00002a18-0000-1000-8000-00805f9b34fb` (`0x2A18`) | `NOTIFY` | Recibe cada medición en un paquete de bytes. |
| **Glucose Measurement Context** | `00002a34-0000-1000-8000-00805f9b34fb` (`0x2A34`) | `NOTIFY` | Contexto opcional (relacionado por `sequenceNumber`). |
| **Glucose Feature** | `00002a51-0000-1000-8000-00805f9b34fb` (`0x2A51`) | `READ` | Capacidades del sensor (opcional). |
| **RACP (Control Point)** | `00002a52-0000-1000-8000-00805f9b34fb` (`0x2A52`) | `WRITE`, `INDICATE` | Envío de comandos de consulta y recepción de confirmación final. |
| **Descriptor CCCD** | `00002902-0000-1000-8000-00805f9b34fb` (`0x2902`) | `WRITE` | Habilitar `Notifications` / `Indications`. |

---

## 3. Hallazgos reales del firmware TaiDoc (Validados en nRF Connect y hardware físico)

Durante las pruebas contra el GlucoQuick GD50 físico se comprobaron comportamientos específicos del firmware TaiDoc que condicionan la arquitectura final:

1. **Almacenamiento LIFO y desplazamiento de `sequenceNumber`:**
   - El glucómetro almacena y transmite las lecturas en **orden descendente por fecha** (la medición más reciente primero).
   - Al insertar una toma nueva, el firmware **desplaza en `+1` el `sequenceNumber` de todas las lecturas anteriores** (ej. la que antes era `seq=131` pasa a `seq=132`). En consecuencia, `(deviceId, sequenceNumber)` **no es estable** como clave de deduplicación.
2. **Limitaciones verificadas en comandos RACP (nRF Connect):**
   - `01 05` (*First record*) y `01 06` (*Last record*): el firmware ignora el filtro y **vuelca todo el historial completo**.
   - `01 02` (*Less than or equal*): devuelve **solo 1 registro** seguido de `06-00-01-06` (*No records found*).
   - `01 03 02 ...` (*Greater than or equal* con filtro de fecha/hora): responde **`06-00-01-09`** (*Operand not supported*).
3. **Velocidad real de transferencia:**
   - ~**90 ms por paquete** en orden descendente por fecha, lo que hace viable solicitar `01 01` (*All records*) y aplicar corte temprano determinista en sincronizaciones posteriores.
4. **Advertising mientras existe enlace GATT activo:**
   - Si el GD50 mantiene una conexión GATT abierta con el teléfono, **deja de emitir paquetes de advertising** y no aparece en un escaneo BLE convencional hasta cerrar el enlace o reutilizar el dispositivo ya conectado.

---

## 4. Requisitos de conexión, ciclo de vida y cierre físico GATT (Android 12+)

1. **Permisos (`AndroidManifest.xml` y runtime):**
   - Declarados y solicitados `BLUETOOTH_SCAN` (con `android:usesPermissionFlags="neverForLocation"`) y `BLUETOOTH_CONNECT`.
   - Verificación previa de permisos y estado del adaptador Bluetooth; si está apagado o faltan permisos, se emite `BleSyncState.Error` manteniendo disponible el historial local y el registro manual (RNF-06).
2. **Librería utilizada:**
   - **`no.nordicsemi.android:ble`** y **`no.nordicsemi.android:ble-ktx`** (`Gd50BleManager : BleManager`).
3. **Detección previa de dispositivos ya conectados (`Gd50Scanner`):**
   - Antes de iniciar `BluetoothLeScanner.startScan(...)`, `Gd50Scanner.findConnectedGd50()` consulta `BluetoothManager.getConnectedDevices(BluetoothProfile.GATT)` buscando coincidencia por nombre (`GLUCOQUICK GD50`) o MAC conocida (`knownDeviceIds`), evitando fallos de escaneo si el equipo sigue enlazado.
4. **Secuencia obligatoria de suscripción (`Gd50BleManager.initialize()`):**
   1. Conectar al GD50 (`useAutoConnect(false)`, timeout 20 s) y descubrir `0x1808`.
   2. **Suscripción estrictamente secuencial** en la cola GATT de Nordic:
      - `Notifications` en `0x2A18`.
      - `Notifications` en `0x2A34` (si la característica existe).
      - `Indications` en `0x2A52`.
   3. **Vinculación (*Bond*) bajo demanda:** observada mediante `BondingObserver` (transición a `BleSyncState.Bonding`) antes de escribir en `0x2A52`.
   4. **Una sola operación RACP a la vez** sobre `0x2A52`. Nunca se construye ni envía el OpCode de borrado (`0x02`).
5. **Serialización y cierre físico garantizado:**
   - **Serialización (`Gd50SyncCoordinator`):** el flujo completo corre bajo `syncMutex.withLock` (`kotlinx.coroutines.sync.Mutex`), garantizando que una sesión anterior termine su limpieza GATT antes de instanciar un nuevo `Gd50BleManager`.
   - **Cierre garantizado (`Gd50BleManager.disconnectAndCloseSafely()`):** ejecutado siempre en `finally` dentro de `withContext(NonCancellable)`:
     1. Deshabilitación local inmediata de notificaciones/indicaciones (`gatt.setCharacteristicNotification(..., false)` en `0x2A18`, `0x2A34` y `0x2A52`).
     2. `cancelQueue()` para vaciar operaciones pendientes en la cola secuencial de Nordic.
     3. Intento de `disconnect().suspend()` (timeout `1_500 ms`). Si una operación en curso (como `03 00`) dejó bloqueada la cola interna de `BleManager` o `isConnected` sigue en `true`, se invoca directamente `activeGatt.disconnect()` seguido de `delay(250 ms)` (`FORCED_DISCONNECT_GRACE_MS`) para asegurar el envío de `LL_TERMINATE_IND` al GD50 y el apagado inmediato del LED azul antes de llamar a `close()`.

---

## 5. Protocolo RACP (`0x2A52`) y corte temprano

### Comandos implementados en `RacpProtocol`
| Acción | Bytes (Hex) | Función | Estado en firmware GD50 |
| :--- | :--- | :--- | :--- |
| Historial completo (usado en producción) | `01 01` | `reportAllRecords()` | Soportado. Envía historial en orden descendente (~90 ms/paquete). |
| Abortar operación (corte temprano) | `03 00` | `abortOperation()` | Enviado al alcanzar corte temprano (`ABORT_TIMEOUT_MS = 500 ms`). |
| Contar registros | `04 01` | `countAllRecords()` | Implementado en protocolo; respuesta `05 00 LL HH`. |
| Última lectura | `01 06` | `reportLastRecord()` | En GD50 vuelca todo el historial (no usar para lectura única). |
| Desde secuencia `N` (`>=`) | `01 03 01 LL HH` | `reportFromSequence(N)` | No usado en producción por desplazamiento LIFO de `sequenceNumber`. |
| Hasta secuencia `N` (`<=`) | `01 02 01 LL HH` | `reportUpToSequence(N)` | En GD50 devuelve 1 registro + `06-00-01-06`. |

### Respuestas de cierre (Indicate en `0x2A52`)
- `06 00 01 01`: Transferencia completada con éxito (`RacpResponse.Success`).
- `06 00 01 06`: No hay registros que coincidan (`RacpResponse.NoRecordsFound`).
- Cualquier otro código de respuesta, timeout (60 s) o desconexión previa: se reporta `BleSyncState.Incomplete(savedCount, reason)` si hubo lecturas nuevas guardadas o `BleSyncState.Error(reason)` si no, conservando en Room las lecturas válidas ya persistidas.

### Estrategia de corte temprano (`EarlyStopTracker`)
- **Primera sincronización completa:** `EarlyStopTracker(enabled = false)`. Se descarga todo el historial hasta recibir `Success` / `NoRecordsFound` y se persiste `full_sync_completed_<deviceId> = true` en `SharedPreferences` (`nivela_ble_sync_prefs`).
- **Sincronizaciones posteriores (`hasCompletedFullSync == true`):** `EarlyStopTracker(enabled = true, consecutiveDuplicateThreshold = 5)`.
  - Cada lectura nueva reinicia el contador (`onNewReading()`).
  - Al detectar **5 duplicados consecutivos** (`onDuplicateReading()`), se dispara `TransferOutcome.EarlyStopped`, se envía `03 00` (`abortRacpOperation()`) sin bloquear (timeout 500 ms) y se cierra el enlace físico en `disconnectAndCloseSafely()`.

---

## 6. Decodificación de paquetes (`0x2A18`)

Todos los enteros multibyte son **Little-Endian** (`Gd50PacketParser` y `SfloatDecoder`).

### Estructura según `Flags` (Byte 0)
- **Bit 0 (`0x01`):** `Time Offset Present` (`int16` con signo en minutos, 2 bytes).
- **Bit 1 (`0x02`):** `Glucose Concentration, Type and Sample Location Present` (`SFLOAT` 2 bytes + `Type/Location` 1 byte).
- **Bit 2 (`0x04`):** Unidad de concentración (`0` = `kg/L`, `1` = `mol/L`).
- **Bit 3 (`0x08`):** `Sensor Status Annunciation Present` (2 bytes opcionales al final).
- **Bit 4 (`0x10`):** `Context Information Follows` (paquete asociado en `0x2A34`).

### Reglas estrictas de parseo
1. **Validación de longitud:** Tamaño mínimo obligatorio de 10 bytes (`flags` 1 + `seq` 2 + `baseTime` 7) y validación dinámica según los `flags`.
2. **Fecha y Time Offset:**
   - Lectura de `year` (`uint16`), `month`, `day`, `hour`, `minute`, `second` (`uint8` c/u).
   - Si el bit 0 está activo, se lee `timeOffset` (`int16` en minutos) y se actualiza el último offset activo de la sesión; si no está activo en paquetes posteriores, se hereda el último `timeOffset` de la sesión.
   - Se suma `timeOffset` en minutos a la fecha base (no se trata como zona horaria).
3. **Decodificación SFLOAT (IEEE-11073, 16 bits):**
   - Valores especiales inválidos: `0x07FF` (`NaN`), `0x0800` (`NRes`), `0x07FE` (`+INF`), `0x0802` (`-INF`), `0x0801` (`RFU`) → `ParseResult.NeedsReview`.
   - Mantisa (12 bits bajos) y exponente (4 bits altos) en complemento a 2; valor = `mantissa * 10^exponent`.
   - Normalización a `mg/dL`: `kg/L` × `100_000.0`; `mol/L` × `18_015.6` (redondeado a entero).
4. **Datos inválidos o incompletos:**
   - Falta de concentración, SFLOAT especial, paquete truncado, valor `<= 0` o fecha inválida → `ParseResult.NeedsReview` (nunca se convierte a `0 mg/dL` ni se sustituye la fecha por la hora de importación).

---

## 7. Vectores de prueba reales (Capturados del GD50 en nRF Connect)

1. **Vector 1:** `03 83 00 EA 07 02 19 0A 0E 00 00 00 70 B0 11`
   - Esperado: `sequenceNumber = 131`, `deviceTime = 2026-02-25T10:14:00`, `timeOffset = 0`, `glucoseMgDl = 112`, `sampleType = 1`, `sampleLocation = 1`, `contextFollows = false`.
2. **Vector 2:** `03 84 00 EA 07 02 17 16 12 00 00 00 10 B1 11`
   - Esperado: `sequenceNumber = 132`, `deviceTime = 2026-02-23T22:18:00`, `timeOffset = 0`, `glucoseMgDl = 272`.
3. **Vector 3:** `03 85 00 EA 07 02 17 00 30 00 00 00 B6 B0 11`
   - Esperado: `sequenceNumber = 133`, `deviceTime = 2026-02-23T00:48:00`, `timeOffset = 0`, `glucoseMgDl = 182`.
4. **Casos borde cubiertos en tests:**
   - SFLOAT `NaN` (`0x07FF`) y valores especiales → `NeedsReview`.
   - Paquete truncado (< 10 bytes o sin bytes de concentración cuando el flag lo indica) → `NeedsReview`.
   - Fecha inválida (ej. mes `13` o día `32`) → `NeedsReview`.
   - Time Offset positivo y negativo (`+60` y `-30` min) y herencia del offset en paquete posterior sin bit 0 activo.
   - Concentración en `mol/L` (bit 2 = `1`).

---

## 8. Persistencia, deduplicación y trazabilidad (Room v2)

- **Esquema (`NivelaDatabase` v2 / `GlucoseReadingEntity`):**
  - Tabla `glucose_readings` con índice compuesto en `(deviceId, originalTimestamp, valueMgDl)` e índice en `(deviceId)`.
- **Deduplicación resistente a LIFO (`GlucoseReadingRepository.importBleResult()`):**
  - Deduplicación idempotente por **`(deviceId, originalTimestamp, valueMgDl)`** (`dao.findByDeviceAndMeasurement(...)`). Aunque el firmware TaiDoc desplace `sequenceNumber` en `+1` al registrar una toma nueva, las lecturas previas se reconocen como `BleImportOutcome.DuplicateIgnored` y no generan duplicados ni falsos conflictos.
  - Los paquetes inválidos (`ParseResult.NeedsReview`) se registran con `reviewStatus = ReviewStatus.NEEDS_REVIEW`, `valueMgDl = null`, `originalTimestamp = null`, deduplicados por `(deviceId, reviewReason)`.
- **Conservación e inmutabilidad de marcas de tiempo (RNF-03):**
  1. `originalTimestamp`: fecha/hora ISO-8601 reportada por el glucómetro (**inmutable**; `GlucoseReadingDao.updateUserFields(...)` jamás la modifica).
  2. `effectiveTimestamp`: inicialmente igual a `originalTimestamp`, editable por la usuaria si el reloj del equipo estaba desfasado.
  3. `importedAt`: momento real (`epoch ms`) de descarga o registro.
- **Separación de flujos de consulta:**
  - `observeValidReadings()`: emite únicamente lecturas `ReviewStatus.OK` con `valueMgDl > 0` y fechas válidas, mapeadas a `PreviewReading`.
  - `observeReadingsNeedingReview()`: emite por separado las lecturas en estado `NEEDS_REVIEW`, `CONFLICT` o que no superan el mapeo seguro, manteniéndolas fuera del listado clínico normal.
- **Estados visibles de sincronización (`BleSyncState` — RF-02 / RNF-05):**
  - `Idle`, `Scanning`, `Connecting`, `Bonding`, `Syncing(receivedCount)`, `Completed(newCount, totalCount, latestReadingId)`, `NoNewReadings`, `Incomplete(savedCount, reason)`, `Error(reason)`.

---

## 9. Resumen de pruebas y validación

### Pruebas unitarias automatizadas (26/26 aprobadas)
| Suite | Archivo | Tests | Cobertura principal |
| :--- | :--- | :---: | :--- |
| `Gd50PacketParserTest` | `app/src/test/java/com/nivela/app/ble/protocol/Gd50PacketParserTest.kt` | 11 | Vectores reales GD50, `mol/L`, `timeOffset` +/- y herencia, SFLOAT `NaN`/especiales, truncados y fechas inválidas. |
| `RacpProtocolTest` | `app/src/test/java/com/nivela/app/ble/protocol/RacpProtocolTest.kt` | 9 | Construcción de comandos (`01 01`, `01 06`, `01 02`, `01 03`, `04 01`, `03 00`), parseo de respuestas (`Success`, `NoRecordsFound`, `RecordCount`, `Error`, `Invalid`). |
| `EarlyStopTrackerTest` | `app/src/test/java/com/nivela/app/ble/protocol/EarlyStopTrackerTest.kt` | 3 | Disparo tras 5 duplicados consecutivos, reinicio al llegar lectura nueva y modo deshabilitado en primera descarga. |
| `GlucoseReadingRepositoryTest` | `app/src/test/java/com/nivela/app/data/GlucoseReadingRepositoryTest.kt` | 3 | Deduplicación por `(deviceId, originalTimestamp, valueMgDl)` ante desplazamiento de `sequenceNumber`, inmutabilidad de `originalTimestamp` y separación en `observeReadingsNeedingReview()`. |

### Pruebas físicas aprobadas en hardware real (GlucoQuick GD50)
- **Historial completo:** Primera sincronización descarga todo el historial en Room y marca `hasCompletedFullSync`.
- **Lectura nueva:** Nueva toma en el glucómetro importada correctamente pese al desplazamiento `+1` de `sequenceNumber` en el resto del historial.
- **0 duplicados:** Resincronización sin tomas nuevas termina en `NoNewReadings` con 0 duplicados en Room tras activar el corte temprano (5 duplicados consecutivos).
- **Modo offline:** Con Bluetooth apagado o sin permisos, reporta estado de error claro y mantiene operativo el historial y el registro manual.
- **Cierre rápido:** Tras corte temprano (`03 00`) o finalización normal, `disconnectAndCloseSafely()` corta el enlace GATT y apaga el LED azul de inmediato, permitiendo reconexiones consecutivas sin bloqueo.
