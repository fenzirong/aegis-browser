# Aegis Browser

An Android browser with per-profile fingerprint isolation, MV3 extension support hooks, and a
lean install footprint (**hard limit: 80 MB installed**). Kotlin 2.0 + Jetpack Compose, minSdk 26,
targetSdk 35.

> Scaffold status: build system, shared data contracts, manifest/resources, unit tests and CI are
> in place. Feature modules (fingerprint injection, extension host, proxy engine, tab manager) are
> built on top of the contracts in `data/model`.

## Stack

| Layer | Choice |
| --- | --- |
| Language | Kotlin 2.0.21 |
| UI | Jetpack Compose (BOM `2024.12.01`), Material 3 |
| Build | AGP 8.7.3, Gradle 8.11.1, JDK 17 |
| DI / codegen | KSP 2.0.21-1.0.28 |
| Persistence | Room 2.6.1, DataStore Preferences 1.1.1 |
| Crypto | androidx.security:security-crypto |
| Network | OkHttp 4.12.0 |
| Web | androidx.webkit 1.12.1 |
| Misc | kotlinx.serialization 1.7.3, ZXing core 3.5.3 |

## Build

```bash
# Local (requires Android SDK + JDK 17)
./gradlew testDebugUnitTest assembleDebug assembleRelease

# Wrapper comes from Gradle 8.11.1; CI also provisions Gradle via
# gradle/actions/setup-gradle@v4 with gradle-version: 8.11.1
```

Release builds always produce an installable APK: when `RELEASE_STORE_FILE`,
`RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` are absent (env or
`local.properties`), the release build falls back to the debug signing config. Provide the four
values to sign with a real keystore.

## Size discipline (≤ 80 MB installed)

* `isMinifyEnabled` + `isShrinkResources` + R8 full mode on release.
* No native libraries shipped, no ABI splits, no density splits.
* Resource configs limited to `en` and `zh-rCN`.
* `packaging.resources.excludes` drops license/notice/metadata noise.
* CI unzips each APK and fails the job if either the APK or the unpacked tree reaches 80 MB.

## Data contracts

`app/src/main/java/com/aegis/browser/data/`

| File | Contents |
| --- | --- |
| `model/BrowserModels.kt` | `FingerprintProfile`, `InstalledExtension`, `BookmarkEntity`, `HistoryEntity`, `DownloadEntity`, `SavedCredential`, `BrowserSettings` |
| `db/AegisDaos.kt` | `ProfileDao`, `ExtensionDao`, `BookmarkDao`, `HistoryDao`, `DownloadDao`, `CredentialDao` |
| `db/AegisDatabase.kt` | `@Database` (6 entities, v1) + `getInstance(context)` singleton |
| `SettingsRepository.kt` | DataStore-backed `settingsFlow` + `updateSettings(transform)` |

Fingerprint seeds make every spoofed surface deterministic per profile: identical canvas/WebGL/
audio noise, identical `navigator` surface, identical proxy egress across sessions.

## Project layout

```
aegis-browser/
├── .github/workflows/build.yml
├── gradle/libs.versions.toml
├── gradle/wrapper/gradle-wrapper.properties
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/java/com/aegis/browser/
│       │   ├── AegisApplication.kt
│       │   ├── MainActivity.kt          # WebView + Compose shell
│       │   ├── data/{model,db}/*.kt
│       │   ├── data/SettingsRepository.kt
│       │   └── ui/theme/Theme.kt
│       ├── main/res/…
│       └── test/java/com/aegis/browser/ModelsTest.kt
└── settings.gradle.kts / build.gradle.kts / gradle.properties
```

## CI

`.github/workflows/build.yml` — on push to `main`, PRs and manual dispatch: JDK 17 (temurin),
Gradle 8.11.1, `gradle testDebugUnitTest assembleDebug assembleRelease`, APK + unpacked size gate
(< 80 MB), uploads debug and release APKs plus the unit-test report.
