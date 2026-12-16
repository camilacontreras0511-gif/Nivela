# Especificación Técnica — Módulo BLE GlucoQuick GD50 (`nivela-mobile`)

## 1. Objetivo y alcance
Integrar la lectura automática de glucometrías por Bluetooth Low Energy (BLE) desde el glucómetro **GlucoQuick GD50** (fabricado por TaiDoc, referencia interna TD-4286) dentro de la app Android existente, persistiendo los datos en la base de datos local (Room) sin alterar ni romper las pantallas de interfaz ya construidas.

**Restricciones clave:**
- **Separación modular (RNF-07):** Aislar el transporte BLE, el protocolo RACP y el decodificador de paquetes en un paquete/módulo propio (ej. `com.nivela.ble` o submódulo `:gd50-ble`). El parser y RACP deben ser **Kotlin puro** (sin dependencias de `android.*`) para poder validarlos con pruebas unitarias JUnit.
- **No tocar UI innecesariamente:** Conectar únicamente con los ViewModels, repositorios y DAOs existentes que gestionan el botón «Sincronizar», los estados de sincronización y el listado de lecturas.
- **Offline-first:** Todo se guarda localmente en Room. No hacer llamadas a APIs externas.
- **Privacidad (RNF-04):** No registrar valores de glucosa, fechas personales ni datos sensibles en Logcat en builds de release (y evitar exponerlos en logs innecesarios).

---

## 2. Perfil GATT del GlucoQuick GD50 (Validado con hardware real)

- **Nombre BLE anunciado:** `GLUCOQUICK GD50`
- **MAC de referencia (pruebas):** `C0:26:DA:3E:FF:65`
- **Capacidad interna:** Hasta 450 mediciones.
- **Timeout de inactividad:** ~60 segundos (`Error 8: GATT CONN TIMEOUT`). El flujo desde la conexión hasta el envío del comando RACP debe ejecutarse automáticamente y sin esperar interacción del usuario.
- **Reloj del equipo:** NO expone `Current Time Service (0x1805)`. No intentar escribir la hora al glucómetro.

| Elemento | UUID | Propiedades | Uso |
| :--- | :--- | :--- | :--- |
| **Glucose Service** | `00001808-0000-1000-8000-00805f9b34fb` (`0x1808`) | Primary Service | Servicio principal de glucosa. |
| **Glucose Measurement** | `00002a18-0000-1000-8000-00805f9b34fb` (`0x2A18`) | `NOTIFY` | Recibe cada medición en un paquete de bytes. |
| **Glucose Measurement Context** | `00002a34-0000-1000-8000-00805f9b34fb` (`0x2A34`) | `NOTIFY` | Contexto opcional (relacionado por `sequenceNumber`). |
| **Glucose Feature** | `00002a51-0000-1000-8000-00805f9b34fb` (`0x2A51`) | `READ` | Capacidades del sensor (opcional). |
| **RACP (Control Point)** | `00002a52-0000-1000-8000-00805f9b34fb` (`0x2A52`) | `WRITE`, `INDICATE` | Envío de comandos de consulta y recepción de confirmación final. |
| **Descriptor CCCD** | `00002902-0000-1000-8000-00805f9b34fb` (`0x2902`) | `WRITE` | Habilitar `Notifications` / `Indications`. |

---

## 3. Requisitos críticos de conexión en Android (Android 12+)

1. **Permisos (`AndroidManifest.xml` y runtime):**
   - Declarar y solicitar `BLUETOOTH_SCAN` (con `android:usesPermissionFlags="neverForLocation"` si no se requiere ubicación para BLE) y `BLUETOOTH_CONNECT`.
   - Verificar que el adaptador Bluetooth esté encendido antes de escanear; si está apagado o falta permiso, emitir un estado claro y mantener disponible el historial y la captura manual (RNF-06).
2. **Librería recomendada:**
   - Usar **`no.nordicsemi.android:ble`** (Nordic BLE Library para Android) o `no.nordicsemi.android:ble-ktx`. Evita los bugs comunes de `BluetoothGatt` en Android, gestiona automáticamente la cola secuencial de operaciones GATT y el proceso de *Bonding*.
3. **Secuencia obligatoria de transferencia:**
   1. Conectar al dispositivo `GLUCOQUICK GD50` y descubrir el servicio `0x1808`.
   2. **Suscripción estrictamente secuencial** (esperar confirmación de cada escritura en `0x2902` antes de lanzar la siguiente):
      - Habilitar `Notifications` en `0x2A18`.
      - Habilitar `Notifications` en `0x2A34` (si la característica existe).
      - Habilitar `Indications` en `0x2A52`.
   3. **Vinculación (*Bond*) bajo demanda:** El GD50 se conecta inicialmente sin vincular y solicita el *Bond* al escribir en los descriptores `0x2902`. Esperar a que pase a `BOND_BONDED` y confirmar que las suscripciones quedaron activas antes de enviar comandos a `0x2A52`.
   4. **Ejecutar una sola operación RACP a la vez** sobre `0x2A52`. Nunca enviar comandos de borrado (`0x02`) para no alterar la memoria del glucómetro.
   5. Recibir todas las notificaciones en `0x2A18` (y `0x2A34` si aplica) hasta recibir la indicación de cierre en `0x2A52`.

---

## 4. Protocolo RACP (`0x2A52`)

### Comandos de escritura (Write)
| Acción | Bytes (Hex) | Descripción |
| :--- | :--- | :--- |
| Última lectura (pruebas) | `01 06` | `OpCode 0x01` (Report stored records) + `Operator 0x06` (Last record). |
| Historial completo (MVP) | `01 01` | `OpCode 0x01` + `Operator 0x01` (All records). |
| Desde secuencia `N` inclusive | `01 03 01 LL HH` | `OpCode 0x01` + `Operator 0x03` (`>=`) + `Filter 0x01` (Seq) + `uint16` Little-Endian. Ej. `N=131`: `01 03 01 83 00`. |
| Contar registros | `04 01` | `OpCode 0x04` + `Operator 0x01`. Respuesta esperada: `05 00 LL HH`. |

### Respuestas de cierre (Indicate en `0x2A52`)
- `06 00 01 01`: Transferencia completada con éxito (`Success`).
- `06 00 01 06`: No hay registros que coincidan (`No records found`).
- Cualquier otro código de respuesta o desconexión previa a recibir `06 00 ...`: marcar como **sincronización incompleta / error**, conservando en Room las lecturas válidas ya recibidas.

---

## 5. Decodificación de paquetes (`0x2A18`)

Todos los enteros multibyte son **Little-Endian**.

### Estructura según `Flags` (Byte 0)
- **Bit 0 (`0x01`):** `Time Offset Present` (`int16` con signo en minutos, 2 bytes).
- **Bit 1 (`0x02`):** `Glucose Concentration, Type and Sample Location Present` (`SFLOAT` 2 bytes + `Type/Location` 1 byte).
- **Bit 2 (`0x04`):** Unidad de concentración (`0` = `kg/L`, `1` = `mol/L`).
- **Bit 3 (`0x08`):** `Sensor Status Annunciation Present` (2 bytes opcionales al final).
- **Bit 4 (`0x10`):** `Context Information Follows` (llegará un paquete en `0x2A34` con el mismo `sequenceNumber`).

### Reglas estrictas de parseo
1. **Validación de longitud:** Verificar tamaño mínimo obligatorio (10 bytes: `flags` 1 + `seq` 2 + `baseTime` 7) y validar dinámicamente los bytes restantes según los `flags`.
2. **Fecha y Time Offset:**
   - Leer `year` (`uint16`), `month`, `day`, `hour`, `minute`, `second` (`uint8` c/u).
   - Si el bit 0 está activo, leer `timeOffset` (`int16` con signo en minutos) y guardarlo como el último offset activo de la sesión.
   - Si el bit 0 NO está activo en paquetes posteriores de la misma sesión, aplicar el último `timeOffset` recibido en esa transferencia.
   - Sumar `timeOffset` en minutos a la fecha base. **No tratarlo como zona horaria.**
3. **Decodificación SFLOAT (IEEE-11073, 16 bits):**
   - Valores especiales inválidos: `0x07FF` (`NaN`), `0x0800` (`NRes`), `0x07FE` (`+INF`), `0x0802` (`-INF`), `0x0801` (`RFU`) → devolver estado de revisión.
   - Mantisa: 12 bits bajos en complemento a 2 (`mantissa >= 0x0800 -> mantissa - 0x1000`).
   - Exponente: 4 bits altos en complemento a 2 (`exponent >= 0x08 -> exponent - 0x10`).
   - Valor = `mantissa * 10^exponent`.
   - Normalización a `mg/dL`:
     - Si `kg/L` (bit 2 = 0): multiplicar por `100_000.0` y redondear a entero.
     - Si `mol/L` (bit 2 = 1): multiplicar por `18_015.6` y redondear a entero.
4. **Datos inválidos o incompletos:**
   - Si falta concentración, el SFLOAT es `NaN`/especial, el paquete está truncado, el valor normalizado es `<= 0` o la fecha es inválida → retornar `ParseResult.NeedsReview` (nunca convertir a `0 mg/dL` ni sustituir la fecha de la toma por la hora de importación).

---

## 6. Vectores de prueba reales (Capturados del GD50 en nRF Connect)

Usar estos paquetes reales como casos base en las pruebas unitarias (JUnit):

1. **Vector 1:** `03 83 00 EA 07 02 19 0A 0E 00 00 00 70 B0 11`
   - Esperado: `sequenceNumber = 131`, `deviceTime = 2026-02-25T10:14:00`, `timeOffset = 0`, `glucoseMgDl = 112`, `sampleType = 1`, `sampleLocation = 1`, `contextFollows = false`.
2. **Vector 2:** `03 84 00 EA 07 02 17 16 12 00 00 00 10 B1 11`
   - Esperado: `sequenceNumber = 132`, `deviceTime = 2026-02-23T22:18:00`, `timeOffset = 0`, `glucoseMgDl = 272`.
3. **Vector 3:** `03 85 00 EA 07 02 17 00 30 00 00 00 B6 B0 11`
   - Esperado: `sequenceNumber = 133`, `deviceTime = 2026-02-23T00:48:00`, `timeOffset = 0`, `glucoseMgDl = 182`.
4. **Casos borde a incluir en tests:**
   - SFLOAT con `NaN` (`0x07FF`) → `NeedsReview`.
   - Paquete truncado (< 10 bytes o sin bytes de concentración cuando el flag lo indica) → `NeedsReview`.
   - Fecha inválida (ej. mes `13` o día `32`) → `NeedsReview`.
   - Time Offset positivo y negativo (ej. `+60` y `-30` minutos) y herencia del offset en un paquete posterior sin bit 0 activo.
   - Concentración en `mol/L` (bit 2 = `1`).

---

## 7. Persistencia, deduplicación y trazabilidad (Room)

- **Estrategia MVP:** Descargar el historial disponible (`01 01`) y deduplicar localmente en Room usando `(deviceId, sequenceNumber)`.
- **Conservación de marcas de tiempo (RNF-03):** Guardar por separado:
  1. `originalTimestamp` (fecha/hora que reporta el glucómetro — inmutable en importaciones BLE).
  2. `effectiveTimestamp` (inicialmente igual a `originalTimestamp`, editable por la usuaria si el reloj del glucómetro estaba desfasado).
  3. `importedAt` (momento real de la descarga).
- **Conflictos:** Si ya existe un registro con el mismo `(deviceId, sequenceNumber)` y coincide en valor y fecha base, ignorar (idempotencia). Si difiere en valor o fecha base, marcar conflicto para revisión y preservar el histórico sin sobrescribir silenciosamente.
- **Estados visibles de sincronización (RF-02 / RNF-05):** Reportar a la UI los estados: `Idle`, `Scanning`, `Connecting`, `Bonding`, `Syncing`, `Completed(newCount, totalCount)`, `NoNewReadings`, `Incomplete(savedCount, reason)`, `Error(reason)`.
