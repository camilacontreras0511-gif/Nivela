# Backlog — Nivela Mobile

## Completado (MVP v1.0)
- [x] **Entrega 2 — Integración BLE + Room (`feat/ble-gd50`)** — Spec: `docs/spec-ble.md`
  - Persistencia local con Room v2 (`glucose_readings`) y deduplicación por `(deviceId, originalTimestamp, valueMgDl)`.
  - Protocolo RACP y parser SFLOAT/Time Offset en Kotlin puro (26 tests unitarios).
  - Corte temprano tras 5 duplicados consecutivos (`03 00`), cierre físico GATT (`activeGatt.disconnect()`) y serialización con `Mutex`.
  - Validado en GlucoQuick GD50 físico y en modo 100% offline.
- [x] **Validación física de advertising BLE en GlucoQuick GD50**
  - Hallazgo confirmado en hardware: al retirar la tirilla el GD50 muestra `off` y a los 3–4 s activa advertising BLE automáticamente sin pulsar el botón **M**.
- [x] **Paso a producción con entornos `prod` y `demo` (`feat/produccion-sin-demo`)** — Spec: `docs/spec-produccion.md`
  - Product Flavors en Gradle (`prod`: `com.nivela.app`, `demo`: `com.nivela.app.demo`) con `FileProvider` dinámico (`${applicationId}.fileprovider`) y datos aislados.
  - Desacoplamiento de `DemoReadingStore`, `MAIN_SAMPLE_ID`, `ExampleDate` y etiquetas `"Datos de ejemplo"` en UI y PDFs mediante `BuildConfig.IS_DEMO`.
  - Fechas reales (`LocalDate.now()`) en `TodayScreen`, `Panel.MANUAL`, `Panel.DATES` y `ReportFlow`.
  - `MomentSuggester` (Kotlin puro) conectado a `Panel.CONFIRM` dinámico por `readingId` (disparo BLE y manual).
  - 35/35 tests unitarios aprobados en `prod` y `demo`, y validación física en paralelo de `Nivela` (`prod`) y `Nivela Demo` (`demo`).

## Siguiente — Post-MVP

### Calidad (`feat/revision-ble-ui`)
- [ ] **Lecturas en revisión:** Conectar `observeReadingsNeedingReview()` a un aviso discreto en UI para paquetes BLE corruptos o con fecha inválida.

### Automatización BLE (`feat/ble-background`)
- [ ] **Sincronización automática:** Implementada, pendiente de compilar y probar en el teléfono objetivo. En **Hoy**, activar la sincronización automática después de haber sincronizado el GD50 una vez. El servicio de Android usa un escaneo filtrado por ese glucómetro y muestra un aviso de estado mientras está activo.
  - El aviso «Se ha registrado una nueva glucometría» abre la última lectura válida guardada en esa descarga. Si se recuperan varias, todas quedan en **Historial → Pendientes**. La hora de la toma alimenta la misma sugerencia que usa la sincronización manual.
  - Prueba de aceptación en el GD50: con los avisos habilitados y la pantalla bloqueada, hacer una toma habitual y retirar la tirilla. Comprobar el valor y la hora al tocar el aviso, probar **Cambiar** o **Luego** y repetir la detección con **M** sin registrar otra toma. La segunda detección debe conservar una única lectura y no generar un aviso nuevo.
  - La prueba instrumentada prepara una lectura ficticia a las 12:40, abre el enlace del aviso y comprueba que el momento se puede corregir sin cambiar la hora original. Ejecución pendiente. La documentación anterior registra pruebas físicas del BLE manual y del anuncio del GD50.

### Acompañamiento diario (`feat/recordatorios`)
- [ ] **Recordatorios opcionales:** Notificaciones locales configurables por horario para acompañar las tomas diarias.

### Evolución futura
- [ ] **Catálogo de equivalencias (`feat/catalogo-equivalencias`):** Ampliar la guía nutricional con búsqueda o consulta estructurada de equivalencias.
- [ ] **Opcional — Comidas en Room (`feat/meallog-room`):** Evaluar migración de `MealLog` (actualmente archivos JSON en `noBackupFilesDir`) a Room solo si se requiere edición/borrado o consultas cruzadas.
