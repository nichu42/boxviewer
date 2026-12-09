# Changelog

All notable changes to the BoxViewer project will be documented in this file.

## [Unreleased]

## [0.61] - 2026-12-09

### Fixed
- **Location Search Returned Wrong Continent (`near=` Lat/Lon Swap)**: The app sent `near=lon,lat` but api.opensensemap.org expects `near=lat,lon` (verified live: `near=50.14,8.75` finds Hanau, `near=8.75,50.14` finds nothing). GPS/location search therefore returned far-away boxes (e.g. Somalia for a Hanau query) which the local distance filter correctly excluded — shown as “found but filtered out”. The request order is fixed and the canary now queries `near=52.5,13.4`.
- **Typed Search Failed on De-Googled Devices**: `searchByLocation()` only used the native `Geocoder`, which is empty without Google backends. It now falls back to Photon (4s bounded) → Nominatim so Enter/search works without picking a suggestion.
- **Autocomplete Stalled on Dead Photon**: `photon.komoot.io` currently hangs (canary SKIP/timeout), blocking suggestions for the 15s OkHttp timeout before Nominatim ran. Photon forward/reverse calls are now bounded to 4s (`withTimeoutOrNull`) so Nominatim answers within ~1s. Photon stays primary per policy; it is reused automatically on recovery.

## [0.60] - 2026-12-09

### Fixed
- **Search & History After openSenseMap API Change**: The openSenseMap API changed its response format: search results now come in a compact shape (breaking location and name search with an `_id` error), and sensor history uses a different timestamp field and format (silently emptying chart labels). Search, history charts, and statistics parsing were updated to the new format, with more tolerance so a single unexpected entry can no longer break a whole search.
- **API Shape Canary**: New `scripts/check_api_shapes.py` checks the app's assumptions about all third-party APIs (openSenseMap, Photon, Nominatim) against the live services. It runs daily via `.github/workflows/api-canary.yml`, which files an `api-canary` issue when a reachable API changed shape (and closes it on recovery). Each request is retried before giving up, and unreachable services are skipped rather than reported, so flaky downtime never pages anyone.

## [0.58] - 2026-11-24

### Changed
- **Repository-Based Localization**: Switched translation management from POEditor to direct repository contributions via Pull Requests. Updated in-app translation dialogs (Settings and About), documentation (`README.md`, `CONTRIBUTING.md`), and website links to direct contributors to GitHub.
- **Dependency Updates**: Updated the Compose runtime from BOM 2026.09.00 to 2026.11.01 (Compose 1.13, with graphics and text performance improvements) and Robolectric from 4.17 to 4.18.1. Updated the build toolchain to AGP 9.5.2, Gradle 9.9.2, KSP 2.3.14, and compileSdk 37.2.

## [0.57] - 2026-08-31

### Changed
- **System Status Placement**: Moved the in-app System Status link from About to Settings → API Debug Logging. Updated related documentation and credits.
- **Dependency Updates**: Updated Navigation Compose from 2.9.8 to 2.10.0 and the Roborazzi testing dependencies from 1.72.0 to 1.73.0.

### Fixed
- **API Debug Log Resilience**: Hardened API log parsing, filtering, statistics, and detail rendering against corrupted entries and unexpected null fields. This should fix a crash that could have occured.
- **Memory Trimming**: Removed deprecated memory trim constants and ensured severe low-memory callbacks clear registered and repository caches directly.

## [0.56] - 2026-08-30

### Added
- **System Status Link**: Added an external link to the hosted status page at `https://status.boxviewer.app` (operated by Lightkeeper OÜ / Phare, Estonia, via Bunny CDN, EU) on the About screen Data & Attribution card, the main website footer (`boxviewer.app`), and the share-page footer (`share.boxviewer.app`). The link is tap-gated — no request is made until the user taps it — and attributed in the in-app Third-Party Licenses screen, `CREDITS.md`, and `PRIVACY.md` (EN/DE) with a link to `https://phare.io/legal/privacy-policy`. Helps users distinguish openSenseMap outages from app or connectivity issues.

### Fixed
- **Android 15 Edge-to-Edge**: Activity edge-to-edge setup now runs before activity creation, and Compose screens explicitly use and consume safe-drawing insets. Removed fixed bottom spacing from dashboard and discovery lists so navigation-bar spacing follows the active window insets.

## [0.55] - 2026-08-27

### Added
- **Persisted Address Cache for Saved Boxes**: Reverse-geocoded labels (`City, ST, CC` + `City, State, Country`) are now stored in `saved_boxes` (`addressShort`, `addressFull`, `addressFetchedAt`, `MIGRATION_8_9`). Reopens no longer re-hit Photon/Nominatim per bookmark; 30-day TTL with coordinate-change invalidation. Saves battery/data and is openSenseMap-friendly.

### Changed
- **DEX Optimization Enabled (Play Feb 2027)**: Release builds now use R8 full mode (`isMinifyEnabled`, `isShrinkResources`, `isCrunchPngs`) with keep rules for Moshi/Room/Retrofit/ZXing. DEX 50.2 MB → 6.57 MB (86.9% shrink) in `mapping.txt`; satisfies the ≥25% shrinking/optimization/obfuscation thresholds for apps >10 MB DEX. Apps <10 MB after shrinking are exempt per the size floor. No new runtime dependency.
- **QR Sizes (Memory)**: On-screen canvas fixed `512px` (was density-dependent `720/960px`) → 2 MB; share/save export `1024→768px` → 4.5 MB peak vs 8 MB (PNG ~9 KB, `ErrorCorrectionLevel.H` tolerates 30% logo cover at 22%).

### Fixed
- **Anon RSS + Swap / Bitmap Pressure (Play Feb 2027)**: Photon/Nominatim geocoding now reuses the single `RetrofitClient.okHttpClient` instead of 4 × `new OkHttpClient()`; `HttpLoggingInterceptor` BODY buffering gated to `DEBUG` only; `BoxViewerApplication.onTrimMemory/onLowMemory` → `MemoryTrimmer` aggressively clears `boxLastUpdatedCache`, `boxAddressCache`, `boxFullAddressCache`, `_boxLocations`, `_sensorHistoryCache` and singletons (`ApiLogger.responseCache`, `lastForcedFetchTimes`) on `TRIM_MEMORY_BACKGROUND/MODERATE/COMPLETE/UI_HIDDEN`. Fixes naked `Dispatchers.IO` launches holding context in `cached` and QR `copy()` duplication.
- **QR Bitmap Leaks**: `overlayLogo` recycles source bitmap and `scaledLogo`; `ShareQrDialog` recycles logo and final bitmap after `shareQrImage`/`saveQrToGallery`.

### Technical
- `DB_VERSION 8→9`, `MIGRATION_8_9` (`ALTER TABLE saved_boxes ADD COLUMN addressShort/addressFull/addressFetchedAt`), schema `9.json` exported, `RoomMigrationTest` extended to `3→9` + new `migration8To9_addressColumnsPersistAndUpdate` test.
- Zero-Tap Sign-In Restoration (`Apr 2027`) declared exempt — app has no sign-in (OpenSenseMap unauthenticated, `PRIVACY.md` “no user accounts”); no `androidx.credentials`/`BlockStore` added to preserve de-Googled compatibility (still `LocationManager` only, no GMS). 16 KB page + `targetSdk 37` already compliant.

## [0.54] - 2026-08-26

### Fixed
- **Widget Delivery Race (Android 12+ "Can't load widget")**: The AppWidgetProvider's `onUpdate`, manual-refresh (`ACTION_REFRESH_WIDGET`), and `USER_PRESENT` (wake/unlock) paths previously fired their updates from a `Dispatchers.IO` coroutine without holding the broadcast alive. On Android 12+ the hosting process could be reaped as soon as `onReceive` returned, before `updateAppWidget` ever ran, leaving the launcher showing "Can't load widget" — most visibly after an app update or re-adding a widget on memory-tight devices (e.g. Android 14). All update paths now use `goAsync()` and await delivery.
- **Silent Widget Failures → Visible Fallback**: Widget updates no longer fail silently. `getWidgetConfig`, `buildRemoteViews`, and `updateAppWidget` are guarded with `runCatching`; on any failure (missing config, Room/DB error, build/apply exception) the provider now pushes an always-inflatable "Tap to reconfigure widget" RemoteViews (with a click-to-configure intent) instead of an opaque error. Failures are also logged so they are diagnosable via logcat.

## [0.53] - 2026-08-24

### Added
- **Official Website `boxviewer.app`**: New static website (homepage, changelog, credits, privacy) generated from the project Markdown files and deployed via a shared Bunny CDN workflow, with a light/dark/auto theme toggle.
- **Bug Reports & Feature Requests Section**: Added to the website with download badges for the official release and Google Play open-testing tracks.

### Changed
- **Branding Migration to boxviewer.app**: Replaced GitHub repository links with the new website in the About screen and share page CTA; added `security.txt` for `boxviewer.app`.
- **Deployment Consolidation**: The separate share-page and website deploy workflows were replaced by a single shared reusable Bunny Storage/CDN deploy workflow (with DNS hardening and cache purge fixes).
- **Translation Sync**: Latest POEditor translations pulled for all supported languages (`de`, `cs`, `es`, `fr`, `hu`, `it`, `nl`, `pl`).

### Removed
- **Legacy Codeberg Deep Link Removed**: Dropped the dead `nichu42.codeberg.page` HTTPS App Link from the manifest and deep-link handler. Only `https://share.boxviewer.app` and `boxviewer://box/{id}` links are registered now; stale Play Store deep-link entries disappear once this build is published.

### Dependencies
- Gradle wrapper 9.7.1, Android Gradle Plugin 9.3.2, OkHttp/logging-interceptor 5.5.0, plus Compose BOM, AppCompat, KSP, coroutines, and test-library updates.

## [0.52] - 2026-07-23

### Added
- **Manual JSON Backup & Restore**: Added local JSON file export and import under Settings for saved senseBoxes, app preferences, and widget configurations. Ideal for de-Googled ROMs (GrapheneOS, CalyxOS, LineageOS) and offline data transfers.
- **Widget Restore Support**: Implemented `AppWidgetManager.ACTION_APPWIDGET_RESTORED` handling in `SenseBoxWidgetProvider` (`onRestored`) to seamlessly remap widget IDs and database configurations when restoring Google or system backups on a new phone.
- **Widget Template Pre-filling**: Added fallback template pre-filling in `WidgetConfigScreen` so that manually re-added widgets on a restored device automatically load settings from backed-up widget configurations.

## [0.51] - 2026-07-22

### Fixed
- **Widget Inflation Fix**: Fixed RemoteViews inflation failure ("Can't load widget") on Android 12–15 devices by removing non-remotable progress spinner calls.
- **Temperature Adaptive Coloring**: Fixed temperature value color resolver to support locale-formatted numbers with decimal commas (e.g., German `"15,2"`), preventing improper fallback to orange.
- **API Logger Header Sync**: API log header now updates dynamically to reflect the current app version when the app is updated.

### Added
- **Expanded System Diagnostics**: System Diagnostics copy action now includes active home screen widget counts, system locale, app preferences, database state, and saved crash stack traces.
- **7 New Locales Added**: Integrated complete translations from POEditor for Czech (`cs`), Spanish (`es`), French (`fr`), Hungarian (`hu`), Italian (`it`), Dutch (`nl`), and Polish (`pl`), expanding in-app language picker and system locale support to 8 languages total.

## [0.50] - 2026-07-21

### Added
- **Multi-Language Support**: Added full Android localization infrastructure with POEditor-managed translations. English is the source/fallback language; German is the first target language.
- **Per-App Language Picker**: New in-app language setting defaults to the system locale and supports English and German. Integrated with Android 13+ system app-language settings via `locale_config.xml`.
- **Automated Translation Sync**: Added `.github/workflows/sync-translations.yml` to pull completed POEditor translations into the repository.
- **App-Wide Text Scale**: New setting to adjust app interface text size from 60% to 200%, helpful for tablets and Android Automotive OS. Scales only text (`sp`), not layout (`dp`).
- **Numeric Localization**: Temperature, pressure, wind, coordinate, and percentage values now format with the user's locale-aware decimal/thousands separators.

### Changed
- **German Tone of Voice**: Standardized the German translation to use the informal "du" address throughout.
- **Theme Base**: Switched the app theme parent to `Theme.AppCompat.DayNight.NoActionBar` to support AppCompat per-app locales.

## [0.45] - 2026-07-12

### Changed
- **Project Home Moved to GitHub**: The canonical repository is now `https://github.com/nichu42/boxviewer`. Issue tracking, source browsing, and release downloads have moved from Codeberg to GitHub. This was necessary because the project was not wanted on Codeberg by their community.
- **Web Hosting Moved to bunny.net**: The sharing/deep-link landing page is now hosted on bunny.net (European provider) at `https://share.boxviewer.app` using the high-volume global CDN tier. The previous Codeberg Pages workflow has been replaced by an automated bunny.net Storage Zone sync.
- **Sharing URLs Updated**: senseBox share links now point to `https://share.boxviewer.app/?id=<boxId>`. This is a breaking change. Previous links do no longer work!
- **CI/CD Migration**: Replaced Woodpecker/Forgejo workflows with GitHub Actions — `.github/workflows/release.yml` for signed APK releases and `.github/workflows/deploy-bunny.yml` for web asset deployment.

### Updated
- `PRIVACY.md` (English and German) now discloses bunny.net hosting and global CDN processing.
- `README.md`, `web/index.html`, `web/app.js`, and `web/.well-known/security.txt` now reference GitHub and `share.boxviewer.app`.

## [0.43] - 2026-07-05

### Fixed
- **Widget Vertical Fill / Blank Space**: Fixed a layout issue where the list-style widget left wasted blank space at the top and bottom of the values container, omitting content that would have fit in the widget. Sensor rows are now weight-distributed (`layout_weight="1"`) so they expand to evenly fill the widget's full height, regardless of how many rows are visible (3–6). The container gravity also switched from `center_vertical` to `top` to anchor rows at the top when fewer rows are present.
- **Widget Row-Count Sizing Thresholds**: Switched the row-count computation from the conservative `OPTION_APPWIDGET_MIN_HEIGHT` to the larger of the widget's MIN/MAX height bounds, and added the previously missing 5-row tier. Thresholds are now slightly more generous (140/170/200 dp) so taller widgets show as many rows as actually fit, instead of under-utilizing available space.

## [0.42] - 2026-06-29

### Added
- **Coherent Local Synchronization**: Added instant database-to-widget updates whenever measurements are updated in the app (e.g., during startup synchronization, dashboard refreshes, detail screen sync, or toggling favorites) or when unit and formatting preferences are changed (temperature, pressure, wind units, conditional formatting, and AQI systems). This ensures home screen widgets, the dashboard, and details pages are instantly kept in sync without triggering redundant network calls.
- **Forced Update Rate-Limiting**: Implemented a 15-second rate-limit throttle on manual forced updates per senseBox to prevent hammering the openSenseMap API. Displays a debounced Toast warning if spammed, and gracefully degrades to resolving from the local SQLite cache.
- **Legacy Launcher Icon Fallbacks**: Added legacy square (`ic_launcher.png`) and round (`ic_launcher_round.png`) launcher icons across all density buckets (`mdpi` to `xxxhdpi`) generated from the updated logo. This ensures clean, high-quality, and consistent app icon presentation on older Android versions and system-level components (such as Toast notification headers on Android 12+).

### Changed
- **Launcher Icon Border & Margin Refinement**: Cleaned up the app icon artwork to remove the outer blue frame and built a 60% artwork scale safety margin directly into the source logo WebP file. This ensures the branding crops cleanly inside circular, squircle, and rounded-rectangle launcher shapes, and remains fully unclipped inside system-rendered Toast headers.
- **Launcher & Splash Icon Scaling**: Adjusted the adaptive launcher foreground insets to `8dp` and the startup splash screen icon insets to `32dp` to optimize visibility and render both icons at highly readable, prominent sizes on all devices.

### Fixed
- **Widget Layout Jump**: Fixed a layout jump during widget updates when the header is disabled. The header container and the loading spinner are now hidden entirely if all header elements (box name, update time, and buttons) are disabled by the user or hidden due to widget size constraints.
- **Widget Physical Refresh Force Flag**: Fixed a bug where the `force` parameter was not forwarded to the database repository in `SenseBoxWidgetProvider`, which previously caused manual widget refreshes to be ignored if the database cache was fresh.

## [0.41] - 2026-06-28

### Added
- **Small and Large Home Screen Widgets**: Added two new widget sizes, `senseBox Info (Small 2x1)` and `senseBox Info (Large 4x3)`, in addition to the standard `Medium 3x2` widget.
- **Responsive & Size-Adaptive Widgets**:
  - Widgets dynamically adapt their layout to the size constraints. When a widget's height is too short (< 74dp), it automatically forces the Metric Highlight (GRID) view.
  - Header elements (box name, update time, and action buttons) show or hide dynamically based on the widget's current width constraints to prevent clipping.
  - A visual loading spinner replaces the refresh button while network requests are active.
  - Improved layout background transparency handling.
- **Resilient Alarm Scheduling & Boot Autostart**:
  - Reschedules all widget update alarms automatically upon system reboot (`BOOT_COMPLETED`) or app update (`MY_PACKAGE_REPLACED`).
  - Added `RECEIVE_BOOT_COMPLETED` permission declaration in `AndroidManifest.xml`.
- **QR & Barcode Scanning Integration**:
  - Added QR code scanner integration to the Discovery screen search bar. Users can now scan senseBox IDs or URLs containing box IDs using any external ZXing-compatible barcode scanner app.
- **API Error Toasts**: Displays an error toast when openSenseMap API calls fail, showing the HTTP status code (if applicable) or the network error message.
- **Geocoding & Data Service Attributions**: Added explicit attribution entries for openSenseMap, Photon, and Nominatim (with OpenStreetMap contributors licensing details) in both `AboutScreen` (under 'Data & Geocoding Services') and `README.md` ('Data, Geocoding & Attribution').

### Changed
- **Geocoding Fallback Prioritization**: Prioritized Photon (komoot GmbH, Germany) as the primary geocoding fallback, and Nominatim (OSM Foundation) as the secondary fallback.
- **User-Agent Headers**: Set appropriate dynamic headers identifying `BoxViewer/versionname` on all geocoding (via `SenseBoxViewModel`) and openSenseMap (via Retrofit's `OkHttpClient`) network queries, resolving the version name dynamically from `BuildConfig.VERSION_NAME`.
- **Third-Party Licenses UI**: Restructured the third-party licenses list in `AboutScreen` to be grouped into logical categories (Core UI, Networking, Concurrency, Utilities, Testing) and sorted alphabetically within each category for better organization.
- **Privacy Disclosures**: Updated `PRIVACY.md` to disclose IP address transmission to external services (openSenseMap, Photon, Nominatim) under the GDPR and linked the privacy policies of Photon, Nominatim, and openSenseMap.

### Fixed
- **Cleaned Up Compose State Delegations**: Replaced generic `mutableStateOf` references with type-specific `mutableIntStateOf` and `mutableFloatStateOf` delegates on the Discovery screen to prevent boxing.
- **Refactored NowCast & InstantCast Signature**: Simplified parameter signatures by removing unused `boxId` parameters.

## [0.40] - 2026-06-27

### Added
- **Air Quality Index (AQI) Engine**: Six international standards (US EPA, UK DAQI, EU EAQI, Canada AQHI, India, China). A virtual AQI sensor is synthesized for every box with PM2.5/PM10 readings, and a 12-hour NowCast weighted average is computed from openSenseMap sensor stats.
- **Dedicated AQI Info Screen**: New `AqiInfoScreen` explains each supported AQI standard, breakpoints, and health guidance.
- **Unit Conversion System**: Per-sensor unit switching for temperature (°C/°F/K), pressure (hPa/mbar/Pa/inHg/mmHg), and wind (m/s/km/h/mph/kn). Unit unification normalizes common openSenseMap unit strings before conversion. Includes a JUnit/Robolectric test suite (`ConverterTest.kt`).
- **Settings Screen Rewrite**: New app-level `SettingsScreen` reachable from the dashboard, grouping general app settings, diagnostics/bug reporting, and local-only API debug logging. Diagnostics and API logs can be copied to the clipboard or shared via the native share sheet.
- **Widget Conditional Formatting & AQI Display**: Widget config now supports `useConditionalFormatting` and `aqiDisplayMode`, with matching database migrations (`MIGRATION_6_7`, `MIGRATION_7_8`, schema version 8).

### Changed
- **Discovery "Last Updated" Filter**: Reworked to use minute-level steps (15, 30, 60, 180, 360, 720, 1440, All Time) instead of hours, matching the slider UI.
- **Third-Party Licenses**: Updated `AboutScreen` attribution list for the new dependency set.
- **Canonical Sensor Ordering**: Newly added senseBoxes now default to a consistent sensor order (Temperature → Humidity → PM10 → PM2.5 → AQI → Pressure → Wind → other) on both the dashboard and in widget configuration, rather than the raw API order.

### Fixed
- **Clipboard API**: Replaced the non-existent `LocalClipboard` / `toClipEntry()` calls in the new Settings screen with the standard `LocalClipboardManager` + `AnnotatedString` API.
- **AQI Missing from Default Selection**: The synthesized virtual AQI sensor is now included in the default pre-selected metrics when adding a senseBox to the dashboard or configuring a new widget, provided PM2.5/PM10 data is available.
- **Discovery List Geocoding on De-Googled Devices**: `resolveLocationsFor` now falls back to Nominatim when the native Android `Geocoder` returns no results.
- **Widget Wake-to-Refresh**: Force-triggered updates (`ACTION_SCREEN_ON` / `ACTION_USER_PRESENT`) now bypass the `isInteractive` short-circuit so they don't silently skip on devices where the interactive state lags behind the broadcast.
- **Foreground Polling Lifecycle**: Box detail and dashboard auto-refresh loops are now gated by `repeatOnLifecycle(STARTED)` so they stop when the UI is not in the foreground.
- **Sensor Value Color Thresholds**: `SensorTheme.getValueColor` now applies thresholds to converted canonical units, so values in Kelvin, °F, Pa, inHg, etc. are colored correctly.
- **"All Time" Discovery Filter**: The discovery slider can now select the "All Time" option.

## [0.30] - 2026-06-24
### Added
- **SenseBox Sharing via QR & Deep Links**: Long-press a senseBox on the dashboard or detail screen to open the new Share sheet — generate a QR code (ZXing), share it as a PNG via the native Android share sheet (backed by a new `FileProvider`), or save it directly to the gallery on Android 10+. Recipients scan the QR or open the HTTPS link and land on a new `AddBoxConfirmScreen` previewing the box with explicit **Add to Dashboard** / **View Details** options.
- **Deep Link Entry Points**: Registered `boxviewer://box/{id}` (custom scheme) and an auto-verified HTTPS App Link `https://nichu42.codeberg.page/BoxViewer` so shared links open BoxViewer directly from any chat app or browser, with a graceful web fallback page (`web/index.html` + Open Graph metadata) hosted on Codeberg Pages (`web/.well-known/assetlinks.json` for App Links verification).
- **First-Time User Onboarding**: Comprehensive empty-state on the dashboard for users with no saved senseBoxes — friendly icon, "No senseBoxes added yet" heading, explanatory copy, and an "Add a senseBox" primary CTA, followed by a "What is openSenseMap?" infocard explaining the platform and the role of BoxViewer. On the detail screen, an "Add to Dashboard" call-to-action card appears for unfavorited stations, plus a "Home Screen Widgets" infobox explaining how to add a widget on the home screen. Reorder mode also gained an instructional infocard for drag/remove/save actions.
- **Splash Screen**: Adopted `androidx.core.splashscreen` with a themed `Theme.App.Starting`, dedicated `ic_splash_icon` drawable, and a `splash_background` color that respects dark mode (`values-night/colors.xml`). MainActivity set to `singleTop` launch mode to keep deep-link navigation stable.
- **Widget Localization & RTL Support**: Externalized all hard-coded widget placeholder strings (`Temperatur`, `Feuchte`, `Updated just now`, sensor category labels, `--` no-value markers, content descriptions) into `strings.xml`. Widget layout now uses `marginStart/End` instead of `marginLeft/Right` for proper right-to-left rendering on supported locales.

### Changed
- **Application Identity**: Renamed the entire application package from `com.example` to `de.nichu42.boxviewer` (namespace, `applicationId`, manifest, widget broadcast action prefix, all source files). Aligns the on-disk package with the published app identifier.
- **Signing Key**: Future Codeberg releases are signed with the same release key used for the Google Play closed-testing track. **Existing Codeberg users (0.10) will need to uninstall before installing 0.30** due to the certificate change.
- **Dependency Refresh**: compileSdk & targetSdk bumped to 37. Kotlin 2.4.0, Compose BOM 2026.06, Room 2.8.4, Navigation 2.9.8, Lifecycle 2.11.0, Activity-Compose 1.13.0, core-ktx 1.19.0.
- **Widget Timestamp Legibility**: Bumped the widget "last updated" text from 9sp to 11sp for improved readability at a glance.

### Removed
- **Unused Dependencies**: Dropped Firebase BOM, Google Play Services Location (`play-services-location`), Accompanist Permissions, and the AndroidX Camera libraries — none were linked at runtime, and their removal completes the de-Googled dependency profile mandated by the project charter (no GMS dependencies, no telemetry).
- **Stale Debug Signing Config**: Removed the now-unneeded `debugConfig` signing block from `build.gradle.kts`; debug builds now use Android's default debug keystore as intended.

### Fixed
- **Keystore Gitignore Hygiene**: Replaced the narrow `release-upload-key.jks` ignore pattern with `*.jks` / `*.b64` wildcards to prevent any signing key or base64 export from being committed, regardless of filename.

---

## [0.20] - 2026-05-29
### Added
- **Widget Customization Options**: Users can now configure the widget layout to show Full Details, Value & Unit (hiding category labels), or Value Only (hiding both labels and units).
- **Proportional Scaling**: Both text and sensor icons in the widget now scale up to 200% on Android 12+ (API 31+).
- **Widget Header Toggles**: Switch toggles added to show or hide the manual refresh button, settings configuration gear, senseBox name, and last updated timestamp in the widget header.
- **Home-Screen Reconfigurability**: Enabled Android 12+ widget long-press settings, allowing users to reconfigure placed widgets directly from the home screen.
- **Clean Widget Setup UX**: Removed numbered section headers and introduced horizontal dividers between option sections. Reordered all settings into a logical, natural user flow (Data Choice -> Styling -> UI elements -> Sync Frequency).
- **Graceful Downgrade Protection**: Manually inspects the SQLite database file on launch. If an app downgrade is detected (via sideloading), users are prompted to either clear the database (Start Over) or visit Codeberg to install the matching update.
- **Migration & Upgrade Notices**: Bumps database schema to version 6 and adds `MIGRATION_3_4`, `MIGRATION_4_5`, and `MIGRATION_5_6` paths. Implemented a feature-agnostic notification popup if a destructive schema reset ever occurs.

### Fixed
- **Drag-and-Drop Reordering**: Wrapped metric rows in Compose key blocks to preserve drag gesture states, allowing users to reorder metrics freely without cancellation.
- **Settings Card Alignments**: Constrained visualization format and metric display style choice cards to a uniform height of 80.dp to ensure clean layout alignment regardless of text wrapping.

---

## [0.10] - 2026-05-26
### Added
- **De-Googled Location Integration**: Removed Google Play Services (GMS) dependencies. Replaced `FusedLocationProviderClient` with native Android `LocationManager` (GPS, Network, Passive) for GrapheneOS/LineageOS compatibility.
- **Local Diagnostics & Diagnostics Card**: Integrated local uncaught exceptions crash capture and added a diagnostics card on the About screen with options to view and share logs.
- **OpenStreetMap Nominatim Fallback**: Dual-geocoding supporting Android native geocoder with OSM Nominatim fallback for location coordinates.
- **Smart SQLite Caching**: Implemented a 60-second database query cache cooldown in the repository to prevent redundant openSenseMap API hits.
- **Licenses Screen**: Added a custom open-source libraries license attribution screen.

### Fixed
- **Widget Update Scheduling**: Standardized repeating widget alarms and forced immediate updates when screen turns on or user is present.

---

## [0.10-prerelease] - 2026-05-24
- Initial release of BoxViewer Prerelease.
- Supports senseBox bookmarking, sensor values list representation, discovery map search, and list home screen widgets.
