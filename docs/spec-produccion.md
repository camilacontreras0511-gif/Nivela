# Especificación Técnica — Paso a Producción (`prod` y `demo`) — `nivela-mobile`

**Rama:** `feat/produccion-sin-demo` (apilada sobre `feat/ble-gd50`)  
**Estado:** Completada y validada en dispositivo físico (prod y demo en paralelo)  
**Objetivo:** Desacoplar la app de los datos ficticios y fechas fijas para uso clínico real en `prod`, manteniendo en paralelo una variante `demo` mediante `BuildConfig.IS_DEMO`, sin mover archivos entre source sets ni añadir capas de abstracción innecesarias.

**Fuera de alcance:** Módulo BLE (`com.nivela.app.ble.*`), esquema Room v2, guía nutricional (`PdfRenderer`, `alimentos.tsv`, `MealLog`), UI de lecturas en revisión (`feat/revision-ble-ui`) y segundo plano (`feat/post-mvp`).

---

## 1. Product Flavors y aislamiento (`app/build.gradle.kts`)

Se habilita `buildFeatures { buildConfig = true }` y la dimensión `"environment"` manteniendo `namespace = "com.nivela.app"`:

| Propiedad | `prod` | `demo` |
| --- | --- | --- |
| `applicationId` | `com.nivela.app` | `com.nivela.app.demo` (`applicationIdSuffix = ".demo"`) |
| `versionNameSuffix` | *(ninguno)* | `"-demo"` |
| `resValue("string", "app_name", ...)` | `Nivela` | `Nivela Demo` |
| `buildConfigField("Boolean", "IS_DEMO", ...)` | `false` | `true` |

**Requisitos para instalación en paralelo:**
* Retirar `app_name` de `app/src/main/res/values/strings.xml` si entra en conflicto con `resValue`.
* En `AndroidManifest.xml`, cambiar `FileProvider` a `android:authorities="${applicationId}.fileprovider"`.
* En Kotlin, resolver la autoridad dinámicamente con `"${context.packageName}.fileprovider"` al compartir PDFs.
* El distinto `applicationId` aísla automáticamente Room, `SharedPreferences` y `noBackupFilesDir` entre ambas instalaciones.

---

## 2. Desacoplamiento mediante `BuildConfig.IS_DEMO`

* **Datos iniciales:** `DemoReadingStore` permanece en su ubicación actual, pero solo se inicializa o consulta cuando `BuildConfig.IS_DEMO == true`. En `prod`, la app opera exclusivamente contra Room real (arranque limpio sin lecturas ficticias).
* **Fechas reales (`LocalDate.now()`):** Reemplazar el uso por defecto de `ExampleDate` (`2026-12-11`) por `LocalDate.now()` en `TodayScreen`, `Panel.MANUAL`, `Panel.DATES` y `ReportFlow`. *(Si `demo` requiere apuntar a sus registros semilla, condicionar `ExampleDate` estrictamente a `BuildConfig.IS_DEMO`; en `prod` siempre `LocalDate.now()`).*
* **Etiquetas `"Datos de ejemplo"`:**
  * **UI:** Mostrar badges o subtítulos de ejemplo únicamente cuando `BuildConfig.IS_DEMO == true`.
  * **PDF (`NivelaReportPdf.kt`):** Recibir `isDemo: Boolean = BuildConfig.IS_DEMO` y omitir cualquier mención a `"Datos de ejemplo"` cuando `isDemo == false`.
* **`Panel.CONFIRM` dinámico:**
  * Eliminar el acoplamiento a `MAIN_SAMPLE_ID ("example-146")` en `prod`.
  * Recibir el `readingId` de la lectura real (disparado tras `BleSyncState.Completed.latestReadingId` o al tocar una lectura pendiente). Si la lectura no existe, cerrar el panel sin error.
  * Mostrar valor (`mg/dL`), hora efectiva y sugerencia de `MomentSuggester` con acciones **«Sí»**, **«Cambiar»** y **«Luego»**.
  * Al confirmar o cambiar el momento, persistir en Room sin alterar `originalTimestamp` y evaluar el activador de nota de comida: `> 91 mg/dL` en ayunas, `> 140 mg/dL` 2 h después de desayuno/almuerzo/cena, sin activador en antes de almuerzo/cena/dormir.

---

## 3. `MomentSuggester` (Kotlin puro, solo `LocalTime`)

* **Archivos:** `app/src/main/java/com/nivela/app/domain/MomentSuggester.kt` y `app/src/test/java/com/nivela/app/domain/MomentSuggesterTest.kt`.
* **Reglas técnicas:** Kotlin puro sin dependencias de `android.*` ni de contexto BLE (`0x2A34`). Reutilizar el `enum` de momentos existente en el proyecto para evitar tipos duplicados.

```kotlin
sealed interface MomentSuggestion {
    data class Suggested(val moment: ReadingMoment) : MomentSuggestion // usar el enum existente
    data class Ambiguous(val candidates: List<ReadingMoment>) : MomentSuggestion
}
```

| Franja horaria `[inicio, fin)` | Resultado | Momento(s) |
| --- | --- | --- |
| `05:00` – `08:29` | `Suggested` | En ayunas |
| `08:30` – `11:29` | `Suggested` | 2 h después del desayuno |
| `11:30` – `13:29` | `Suggested` | Antes del almuerzo *(cubre `12:40`)* |
| `13:30` – `16:59` | `Suggested` | 2 h después del almuerzo |
| `17:00` – `19:29` | `Suggested` | Antes de cenar |
| `19:30` – `21:29` | `Suggested` | 2 h después de cenar |
| `21:30` – `23:59` | `Ambiguous` | `[2 h después de cenar, Antes de dormir]` |
| `00:00` – `04:59` | `Ambiguous` | `[Antes de dormir, En ayunas]` |

**Tests unitarios mínimos:** Límites exactos de cada franja (`05:00`, `08:29`, `08:30`, `11:29`, `11:30`, `12:40`, `13:29`, `13:30`, `16:59`, `17:00`, `19:29`, `19:30`, `21:29`) y horas en ambas franjas ambiguas (`21:30`, `22:45`, `23:59`, `00:00`, `03:15`, `04:59`).

---

## 4. Archivos a crear y modificar

| Archivo | Cambio |
| --- | --- |
| `docs/spec-produccion.md` | Crear especificación. |
| `app/build.gradle.kts` | `buildConfig = true`, dimensión `"environment"`, flavors `prod` y `demo`. |
| `app/src/main/AndroidManifest.xml` | `FileProvider` `android:authorities="${applicationId}.fileprovider"`. |
| `app/src/main/res/values/strings.xml` | Retirar `app_name` si colisiona con `resValue`. |
| `app/src/main/java/com/nivela/app/domain/MomentSuggester.kt` | Crear motor de sugerencia por `LocalTime`. |
| `app/src/test/java/com/nivela/app/domain/MomentSuggesterTest.kt` | Crear tests unitarios JUnit. |
| `TodayScreen`, `Panel.MANUAL`, `Panel.DATES`, `Panel.CONFIRM`, `ReportFlow` | Condicionar datos/badges demo a `BuildConfig.IS_DEMO`, usar `LocalDate.now()`, pasar `readingId` dinámico y conectar `MomentSuggester`. |
| `NivelaReportPdf.kt` y llamadores de `FileProvider` | Ocultar `"Datos de ejemplo"` cuando `!isDemo` y usar `"${context.packageName}.fileprovider"`. |

---

## 5. Criterios de aceptación

* [x] `./gradlew testProdDebugUnitTest testDemoDebugUnitTest` aprueba el 100% de los tests (26 existentes + `MomentSuggesterTest`).
* [x] `./gradlew assembleProdDebug assembleDemoDebug` compila sin errores.
* [x] `Nivela` (`com.nivela.app`) y `Nivela Demo` (`com.nivela.app.demo`) se instalan en paralelo en el mismo teléfono sin conflicto de `FileProvider` y con datos completamente aislados.
* [x] En `prod`: arranque limpio con fecha real (`LocalDate.now()`), sin lecturas ficticias ni textos `"Datos de ejemplo"` en UI ni en PDFs (Endocrinología y Nutrición).
* [x] `Panel.CONFIRM` carga la lectura real seleccionada o recién sincronizada por BLE, sugiere el momento con `MomentSuggester` y aplica correctamente los umbrales de nota de comida (`> 91` / `> 140`).
* [x] Sin regresiones en BLE GD50, Room v2, guía nutricional ni `MealLog` en modo 100% offline.