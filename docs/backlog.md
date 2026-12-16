# Backlog — Nivela Mobile

## Completado
- [x] **Entrega 2 — Integración BLE + Room (`feat/ble-gd50`)** — Spec: `docs/spec-ble.md`
  - Persistencia local con Room v2 (`glucose_readings`) y deduplicación por `(deviceId, originalTimestamp, valueMgDl)`.
  - Protocolo RACP y parser SFLOAT/Time Offset en Kotlin puro (26 tests unitarios).
  - Corte temprano tras 5 duplicados consecutivos (`03 00`), cierre físico GATT (`activeGatt.disconnect()`) y serialización con `Mutex`.
  - Validado en GlucoQuick GD50 físico y en modo 100% offline.

## En curso / Siguiente (Bloqueante MVP)
- [ ] **Paso a producción con entornos `prod` y `demo` (`feat/produccion-sin-demo`)** — Spec pendiente: `docs/spec-produccion.md`
  - Configurar Product Flavors en Gradle (`prod`: `com.nivela.app`, `demo`: `com.nivela.app.demo`) para instalar ambas versiones en paralelo.
  - Desacoplar `prod` de `DemoReadingStore`, `MAIN_SAMPLE_ID`, `ExampleDate` y etiquetas `"Datos de ejemplo"` en UI y PDFs.
  - Usar `LocalDate.now()` en `TodayScreen`, `Panel.MANUAL`, `Panel.DATES` y `ReportFlow`.
  - Implementar `MomentSuggester` (Kotlin puro + tests) para hacer dinámico `Panel.CONFIRM` según la hora de la toma.

## Pendiente (Calidad / Post-MVP)
- [ ] **Lecturas en revisión (`feat/revision-ble-ui`):** Conectar `observeReadingsNeedingReview()` a un aviso discreto en UI para paquetes BLE corruptos o con fecha inválida.
- [ ] **Validación física pendiente:** Confirmar si el GD50 activa BLE automáticamente al retirar la tirilla sin pulsar el botón **M**.
- [ ] **Segundo plano y recordatorios (`feat/post-mvp`):** Escaneo pasivo con pantalla bloqueada y recordatorios opcionales por horario.
- [ ] **Opcional — Comidas en Room:** Evaluar migración de `MealLog` (actualmente archivos JSON en `noBackupFilesDir`) a Room solo si se requiere edición/borrado o consultas cruzadas.