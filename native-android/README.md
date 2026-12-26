# Pediatric Diabetes Native Android (Kotlin + Jetpack Compose + Material 3)

Pure native Android port of the Persian RTL pediatric type 1 diabetes family app (v1.8.20).
**Zero WebView, zero Capacitor/Cordova, zero HTML/CSS/JavaScript/TypeScript inside this project.**

## Architecture
- **UI**: Jetpack Compose + Material 3, RTL (`LayoutDirection.Rtl`), light teal & calm night navy themes, edge-to-edge safe insets, ≥48dp touch targets, dynamic font scaling, native Jalali/Shamsi date & time picker dialog.
- **Domain Engines (`domain/`)** — pure Kotlin with zero Android dependencies:
  - `JalaliCalendar.kt`, `PersianDigits.kt`
  - `DoseEngine.kt` (ISPAD 2022/2024 & ADA 2025/2026 Persian explanations, pen-step rounding, exact-threshold confirmation gate, fat/protein extra units added after rounding, >400 typo guard)
  - `SnackRule.kt` (quadratic IOB fade, doctor-confirmed subtraction gate, episodic high-snack safety memory)
  - `FatProtein.kt`, `KetoneGuidance.kt` (max episode-gap guard), `BedtimeCheck.kt` (R7 configured `ketoneThreshold`), `GlucoseAge.kt` (exact-ms 30:00–30:30 stale boundary)
  - `AlarmEngine.kt` (R2 immediate recovery cancellation, 180/720/240 horizons, nearby check merging)
  - `LearningEngine.kt` (suggestion-only by default, stale/context-only exclusion, median/MAD, activity-low & bedtime-high patterns)
  - `FoodModels.kt` (249-item Persian food bank from `res/raw/food_bank.json`, ranking/synonyms, C27 natural unit labels, 7 g zero-unit combined carb allowance)
  - `ReportStats.kt`, `NextStep.kt`, `SettingsValidation.kt`
- **Persistence & Security (`data/`)**:
  - `AppDatabase.kt` (Room v2 with explicit non-destructive `MIGRATION_1_2`, `processed_mutations` fingerprint table, `custom_foods`, `sync_queue`)
  - `SecureTokenStore.kt` (Android Keystore + `EncryptedSharedPreferences`, salted `PBKDF2WithHmacSHA256` manager PIN with 5-attempt lockout)
  - `PreferencesStore.kt` (DataStore)
  - `BackupMigration.kt` (idempotent JSON export/import supporting previous v1.8.20 backups, R3 fail-closed settings check, R6 derived-field fingerprinting, forbidden-key rejection)
  - `SyncRepository.kt` (HTTPS-only offline queue, R1/R4/R5 companion permissions, R8 masked network errors)
- **Native Platform (`platform/`)**:
  - `AlarmScheduler.kt`, `AlarmReceiver.kt`, `BootReceiver.kt`, `SyncWorker.kt` (WorkManager)
  - `ReportExport.kt` (FileProvider Share Sheet + A4 RTL `PdfDocument` doctor report + CSV)
  - `DiabetesWidgetProvider.kt` (home-screen widget)
  - `res/xml/shortcuts.xml` (app shortcuts: ثبت قند، غذا و انسولین، افت قند)

## Build & Test Commands (Requires Android Studio / JDK 17 + Android SDK 35)
```bash
# Run pure JVM unit & property-based tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build minified release APK/AAB (configure your own signingConfig first)
./gradlew assembleRelease
./gradlew bundleRelease
```

## Migration from Previous App (v1.8.20 Web/Capacitor)
1. **Different package name / signature (`ir.example.diabetesnative`)**: Android does not allow install-over upgrade across different package IDs or signing keys.
2. In the previous app: open **Settings → Export JSON backup**.
3. Install this native APK, open **تنظیمات → بازیابی / مهاجرت**, and select the exported JSON file via the Android file picker (SAF).
4. Importing the same backup twice produces **0 duplicates** (tested in `MigrationAndSecurityTest.restoreTwiceProducesZeroDuplicates`).
5. For future updates of this native app: keep the same `applicationId` and release keystore so install-over updates run `MIGRATION_1_2` automatically with zero data loss.

## Honest Build & Verification Notice
This project was authored in a web-only container **without** Java, Gradle, Android SDK, `kotlinc`, emulator, or a physical Android phone.
- **Not yet compiled or executed**: Gradle sync, Kotlin compilation, R8 minification, Room schema export, JVM unit tests (`testDebugUnitTest`), Compose UI tests, APK/AAB signing, and real-device alarm/DND/widget tests MUST be run locally in Android Studio with JDK 17 and Android SDK 35.
- **Verified in container**: Pure native source hygiene (zero `.html`/`.css`/`.js`/`.ts`/`.tsx`/WebView/Capacitor files), valid 249-item `food_bank.json`, and automated privacy scrub.
