# Changelog

All notable changes to BoxViewer are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [0.82] - 2026-12-28

### Changed
- **More Efficient Screen Updates**: App screens now pause background updates when they are no longer visible, helping reduce unnecessary work and battery use.
- **Smoother Settings Controls**: Updated sliders and the API log details panel for a more reliable, consistent experience.
- **More Reliable QR Scanning**: Improved QR code recognition for small or differently sized codes, so scanning a senseBox label works more dependably.

## [0.81] - 2026-12-22

### Changed
- **Under-the-Hood Updates**: Updated a core Android component for improved compatibility and reliability.

## [0.80] - 2026-12-16

### Added
- **Tactile Trend Chart Scrubbing**: Sliding your finger across a sensor's trend chart now gives a subtle vibration tick each time you move to a new reading, making it easier to feel your way along the chart (can be turned off in Settings) (#60).
- **Widget Sensor Charts**: Tapping a temperature, humidity, or other reading on your home screen widget now opens that sensor's trend chart directly (when the widget's refresh button is shown), and you can turn this off for any widget in its settings if you prefer tapping to refresh instead (#61).
- **Detailed Sensor History**: Expanding a sensor now offers an *Explore history* view with a bigger chart, minimum/maximum/average values for the selected period, and preset time ranges from 24 hours to a year — plus a custom range picker where you type or pick exact start and end dates. Longer periods are automatically averaged (hourly or daily) instead of loading every single reading, and downloads are capped so looking back never pulls down more than about 10 MB for one sensor. On metered mobile connections, large history downloads ask for confirmation first (this warning can be turned off in Settings) (#62).

### Changed
- **Wider Trend Charts**: Sensor trend charts now use more of your screen's width. The labels beside the chart now take up only the space they actually need, giving the chart line itself the room that was previously left empty on the right — particularly noticeable on tablets and other large screens.
- **Trend Charts That Stay Current**: Expanding a sensor again now loads newer readings when its chart is more than a minute old, and refreshing on the senseBox Details screen (pull down or tap sync) updates any open charts in place instead of collapsing them first. If a refresh fails, the chart you already see stays on screen.

### Fixed
- **Trend Charts Disappearing After Switching Apps**: Opening the Android multitasking view and returning to BoxViewer could replace a sensor's trend chart with a single fallback reading. Charts now stay loaded when you switch away and back (#60).

## [0.70] - 2026-12-15

### Added
- **Interactive Trend Charts**: Tap or slide your finger across any sensor's historical trend chart on the senseBox Details screen to inspect individual readings with their exact value and timestamp (#58).

### Fixed
- **Missing Trend Charts on Non-English Devices**: Temperature, pressure, and wind trend charts could show "No numerical data points recorded" on devices using commas as decimal separators (such as German, French, or Spanish). Trend charts now render reliably in all languages and number formats (#58).
- **Clipped Compact & Single-Row Widgets**: Tightly resized or one-row home screen widgets now automatically switch to a compact layout that keeps values, icons, AQI labels, and headers readable without cutting them off.
- **Nearby Search Missing Close Stations**: GPS and nearby searches now start close to your location, automatically expand the search area until enough matching stations are found, and sort results nearest-first so stations right next to you are no longer missed.
- **Inaccurate "Last Updated" Times & Activity Filter**: Search results now use actual sensor measurement timestamps rather than old station metadata, so the "last updated" filter reliably hides inactive stations and cards never display outdated or misleading dates.

## [0.61] - 2026-12-09

### Fixed
- **Location Search Looking in the Wrong Region**: Fixed swapped latitude/longitude coordinates in nearby queries that caused location searches to look in the wrong part of the world and filter out local stations.
- **Typed Address Search on De-Googled Devices**: Pressing Search after typing a city or address now falls back to OpenStreetMap (Photon → Nominatim) when the device has no built-in geocoder, so you no longer have to pick from the dropdown first.
- **Faster Address Autocomplete When Photon Is Down**: Address lookups now fall back to Nominatim after 4 seconds instead of stalling for 15 seconds if Photon is unreachable, and automatically switch back once Photon recovers.

## [0.60] - 2026-12-09

### Fixed
- **Compatibility with Updated openSenseMap API**: Updated station search, historical charts, and statistics to match openSenseMap's updated data format, with better resilience so a single unusual station entry can no longer break an entire search.
- **Automated Daily Service Checks**: Added an automated daily check that watches openSenseMap, Photon, and Nominatim for unexpected format changes so compatibility issues are caught early.

## [0.58] - 2026-11-24

### Changed
- **Community Translations on GitHub**: Moved translations from POEditor directly into the GitHub repository so anyone can suggest fixes or new languages via Pull Requests. Updated the in-app translation links and documentation accordingly.
- **Under-the-Hood Updates**: Updated the app's UI framework and build tools for smoother graphics and text rendering.

## [0.57] - 2026-08-31

### Changed
- **System Status Link Location**: Moved the in-app System Status link from the About screen to **Settings → API Debug Logging**.
- **Under-the-Hood Updates**: Updated navigation and testing libraries.

### Fixed
- **More Reliable Debug Log Viewer**: Fixed potential crashes when viewing or filtering incomplete or corrupted diagnostic log entries.
- **Better Low-Memory Handling**: Improved how cached data is cleared when the device is running low on memory.

## [0.56] - 2026-08-30

### Added
- **System Status Page**: Added a link to [status.boxviewer.app](https://status.boxviewer.app) in the app, on [boxviewer.app](https://boxviewer.app), and on the share page so you can quickly check whether openSenseMap is experiencing an outage. Nothing is loaded until you tap the link.

### Fixed
- **Android 15 Edge-to-Edge Layout**: Improved edge-to-edge display handling so lists and navigation bars space cleanly across devices.

## [0.55] - 2026-08-27

### Added
- **Saved Address Cache**: Saved stations now remember their city and country locally for 30 days (refreshing automatically if a station moves), cutting down on repeat lookups and saving battery and data.

### Changed
- **Much Smaller App Size**: Enabled full release optimization, shrinking the app's code size by over 85% while keeping everything working identically.
- **Lighter QR Code Memory Usage**: Reduced the memory footprint of on-screen and exported QR codes while keeping them sharp and reliable to scan.

### Fixed
- **Lower Memory Usage**: Shared a single network client across geocoding lookups, limited verbose network logging to debug builds, cleared caches cleanly in the background, and fixed QR image memory leaks.

## [0.54] - 2026-08-26

### Fixed
- **"Can't Load Widget" on Android 12+**: Fixed a timing issue where Android could stop a widget update before it finished — especially after an app update or on memory-tight devices — leaving a broken widget on the home screen.
- **Helpful Widget Recovery**: If a widget ever runs into an unexpected problem, it now shows a clear "Tap to reconfigure widget" prompt instead of failing silently.

## [0.53] - 2026-08-24

### Added
- **Official Website (`boxviewer.app`)**: Launched [boxviewer.app](https://boxviewer.app) with a homepage, changelog, credits, privacy policy, and a light/dark/auto theme toggle.
- **Bug Reports & Downloads**: Added a dedicated bug-reporting section and download badges for stable releases and Google Play open testing on the website.

### Changed
- **Updated Links to `boxviewer.app`**: Pointed links in the About screen and share page to the new website.
- **Updated Translations**: Pulled the latest community translations for all supported languages.

### Removed
- **Old Codeberg Share Links**: Removed support for the retired `nichu42.codeberg.page` links; BoxViewer now uses `share.boxviewer.app` and `boxviewer://` links.

## [0.52] - 2026-07-23

### Added
- **Backup & Restore (JSON)**: Export and import your saved stations, app preferences, and widget setups as a local file under Settings — great for switching phones or using de-Googled ROMs without cloud backup.
- **Automatic Widget Restore**: Restoring a phone backup now automatically reconnects your home screen widgets to their saved configurations.
- **Smart Widget Pre-Fill**: Manually re-adding a widget on a restored device automatically offers to pre-fill settings from your backup.

## [0.51] - 2026-07-22

### Added
- **7 New Languages**: Added full translations for Czech, Spanish, French, Hungarian, Italian, Dutch, and Polish, bringing BoxViewer to 9 languages total.
- **Richer Diagnostics Copy**: Copying system diagnostics now includes widget counts, language settings, preferences, and saved crash details to make bug reports more helpful.

### Fixed
- **Widget Loading on Android 12–15**: Fixed a widget layout bug that could cause "Can't load widget" errors.
- **Temperature Color Highlighting**: Fixed temperature colors on devices that use commas for decimals (such as German `"15,2"`), which previously fell back to orange.
- **Accurate Version in Debug Logs**: Diagnostic log headers now automatically reflect the current app version after an update.

## [0.50] - 2026-07-21

### Added
- **Multi-Language Support**: Added full localization support with English and German as the first languages, plus an in-app language picker integrated with Android 13+ per-app language settings.
- **App-Wide Text Size Slider**: Adjust text size across the whole app from 60% to 200% independently of your phone's system font size — helpful on tablets and car displays.
- **Localized Numbers**: Temperatures, air pressure, wind speeds, coordinates, and percentages now format using your local decimal and thousands separators.

### Changed
- **Friendly German Tone**: Standardized the German translation to use the informal "du" throughout the app.

## [0.45] - 2026-07-12

### Changed
- **Project Moved to GitHub**: BoxViewer's source code, issue tracker, and releases moved from Codeberg to [github.com/nichu42/boxviewer](https://github.com/nichu42/boxviewer).
- **New Share Page (`share.boxviewer.app`)**: Station sharing links moved to `https://share.boxviewer.app/?id=<boxId>`, hosted on bunny.net (EU). **Breaking change:** older share links no longer work.
- **Updated Documentation & Privacy Policy**: Updated the Privacy Policy (English and German) and project docs to reflect GitHub and bunny.net hosting.

## [0.43] - 2026-07-05

### Fixed
- **Better Widget Space Usage**: List widgets now distribute sensor rows evenly to fill the full widget height instead of leaving empty gaps at the top and bottom, and taller widgets can display up to 5–6 rows when space allows.

## [0.42] - 2026-06-29

### Added
- **Instant Sync Between App and Widgets**: Refreshing data in the app or changing units, colors, or AQI settings now updates your home screen widgets immediately without extra network requests.
- **Gentle Refresh Cooldown**: Added a 15-second cooldown on repeated manual refreshes per station to stay friendly to openSenseMap's servers.
- **Crisp Icons on All Android Versions**: Added square and round fallback launcher icons so the app icon looks sharp on older Android versions and in system notifications.

### Changed
- **Refined App & Splash Icons**: Polished the app icon artwork and spacing so it frames cleanly inside circular, rounded, and squircle launcher icons as well as the startup splash screen.

### Fixed
- **No More Widget Layout Jumps**: Widgets with all header items turned off now hide the header cleanly without jumping during updates.
- **Manual Widget Refresh**: Fixed a bug where tapping the widget's refresh button could be ignored if cached data was still fresh.

## [0.41] - 2026-06-28

### Added
- **Small & Large Widget Sizes**: Added **Small (2×1)** and **Large (4×3)** home screen widgets alongside the standard **Medium (3×2)** size.
- **Size-Adaptive Widgets**: Widgets automatically switch to a single-metric view when resized very short, hide header elements when narrow to avoid clipping, show a subtle spinner while refreshing, and handle background transparency more cleanly.
- **Automatic Widget Resume After Reboot**: Widgets now automatically reschedule their updates after your phone restarts or the app updates.
- **QR & Barcode Scanning in Discovery**: Scan a senseBox QR code or ID straight from the Discovery search bar using any compatible barcode scanner app.
- **Clearer Network Error Messages**: Shows a brief toast message when openSenseMap can't be reached.
- **Data & Geocoding Credits**: Added clear attribution for openSenseMap, Photon, Nominatim, and OpenStreetMap contributors in the About screen and README.

### Changed
- **Faster Address Fallback**: Prioritized Photon as the primary OpenStreetMap address fallback, with Nominatim as backup.
- **Organized Third-Party Licenses**: Grouped open-source licenses in the About screen into clear categories sorted alphabetically.
- **Updated Privacy Policy**: Added clear GDPR disclosures and links to the privacy policies of openSenseMap, Photon, and Nominatim.

## [0.40] - 2026-06-27

### Added
- **Air Quality Index (AQI) Engine**: Built-in AQI support for six international standards (US EPA, UK DAQI, EU EAQI, Canada AQHI, India, China), automatically adding a virtual AQI sensor and 12-hour NowCast average for stations with PM2.5 or PM10 readings.
- **AQI Info Screen**: Added an in-app guide explaining each AQI standard, scale, and health category.
- **Local Unit Conversion**: Switch units for temperature (°C/°F/K), pressure (hPa/mbar/Pa/inHg/mmHg), and wind (m/s, km/h, mph, knots) right on your device.
- **Redesigned Settings Screen**: Grouped general settings, units, AQI, diagnostics, and opt-in local API debug logging into a clean new Settings screen reachable from the dashboard.
- **Widget Colors & AQI Display Modes**: Widgets now support value-based color coding and customizable AQI display styles.

### Changed
- **Finer "Last Updated" Filter**: Switched the Discovery freshness slider to minute-level steps (15 min up to 24 hours, plus All Time).
- **Consistent Sensor Order**: Newly added stations now order sensors consistently (Temperature → Humidity → PM10 → PM2.5 → AQI → Pressure → Wind → others) across the dashboard and widgets.

### Fixed
- **Default AQI Selection**: Newly added stations and widgets now include the virtual AQI sensor by default when particulate data is available.
- **De-Googled Discovery Labels**: Station location labels in Discovery now fall back to OpenStreetMap when the device has no built-in geocoder.
- **Reliable Wake-to-Refresh**: Widgets now refresh more reliably when waking or unlocking the screen.
- **Battery-Friendly Foreground Refresh**: Dashboard and detail auto-refreshes now pause properly when the app leaves the foreground.
- **Accurate Color Thresholds Across Units**: Color coding now works consistently even when stations report in Kelvin, °F, Pa, or inHg.
- **"All Time" Filter Option**: Fixed the Discovery slider so "All Time" can be selected cleanly.

## [0.30] - 2026-06-24

### Added
- **Share Stations via QR Code & Links**: Long-press any station to generate a QR code, share it as an image, save it to your gallery, or send a link that opens directly in BoxViewer with a preview before adding.
- **Friendly Onboarding**: Added helpful empty-state guides explaining openSenseMap, how to add your first station, how to reorder sensors, and how to set up home screen widgets.
- **Themed Splash Screen**: Added a clean startup splash screen that adapts to light and dark mode.
- **Widget Right-to-Left Support**: Improved widget layout alignment for right-to-left languages.

### Changed
- **Unified App Signing**: Aligned release signing with Google Play. **Note:** Users upgrading from `0.10` needed to uninstall first before installing `0.30`.
- **More Readable Widget Timestamps**: Increased the "last updated" text size in widgets for better legibility at a glance.

### Removed
- **Zero Google Play Services**: Removed all unused Firebase and Google Play Services libraries to keep BoxViewer 100% de-Googled and tracker-free.

## [0.20] - 2026-05-29

### Added
- **Flexible Widget Styles**: Choose between Full Details, Value & Unit, or Value Only for home screen widgets.
- **Scalable Widget Text & Icons**: Scale widget text and icons up to 200% on Android 12+.
- **Customizable Widget Header**: Toggle the station name, last updated time, refresh button, and settings gear individually.
- **Edit Widgets from the Home Screen**: Long-press any placed widget on Android 12+ to reconfigure it directly.
- **Cleaner Widget Setup**: Reorganized widget settings into a clear, natural order with clean section dividers.
- **Safe Downgrade Handling**: If an older app version is ever installed over a newer one, BoxViewer asks whether to start fresh or update instead of silently wiping your saved stations.

### Fixed
- **Smoother Metric Reordering**: Fixed drag-and-drop reordering so rows no longer cancel mid-drag.
- **Consistent Settings Card Heights**: Aligned multi-column option cards in settings to uniform heights.

## [0.10] - 2026-05-26

### Added
- **De-Googled Location Support**: Replaced Google Play Services location with native Android GPS/network location for GrapheneOS, CalyxOS, and LineageOS compatibility.
- **Local Crash & Diagnostic Logs**: Added an on-device diagnostics card in About so you can view and share troubleshooting details manually.
- **OpenStreetMap Fallback**: Added OpenStreetMap Nominatim as a fallback for location lookups when no built-in geocoder is available.
- **Smart 60-Second Cache**: Cached sensor readings locally for 60 seconds to save battery and avoid redundant openSenseMap requests.
- **Open-Source Licenses Screen**: Added a dedicated in-app screen listing all open-source libraries and licenses.

### Fixed
- **Reliable Widget Updates**: Standardized periodic widget updates and added instant refresh when turning on or unlocking the screen.

## [0.10-prerelease] - 2026-05-24

### Added
- First prerelease of BoxViewer with station bookmarking, live sensor lists, station discovery, and home screen widgets.

[Unreleased]: https://github.com/nichu42/boxviewer/compare/v0.82...HEAD
[0.82]: https://github.com/nichu42/boxviewer/compare/v0.81...v0.82
[0.81]: https://github.com/nichu42/boxviewer/compare/v0.80...v0.81
[0.80]: https://github.com/nichu42/boxviewer/compare/v0.70...v0.80
[0.70]: https://github.com/nichu42/boxviewer/compare/v0.61...v0.70
[0.61]: https://github.com/nichu42/boxviewer/compare/v0.60...v0.61
[0.60]: https://github.com/nichu42/boxviewer/compare/v0.58...v0.60
[0.58]: https://github.com/nichu42/boxviewer/compare/v0.57...v0.58
[0.57]: https://github.com/nichu42/boxviewer/compare/v0.56...v0.57
[0.56]: https://github.com/nichu42/boxviewer/compare/v0.55...v0.56
[0.55]: https://github.com/nichu42/boxviewer/compare/v0.54...v0.55
[0.54]: https://github.com/nichu42/boxviewer/compare/v0.53...v0.54
[0.53]: https://github.com/nichu42/boxviewer/compare/v0.52...v0.53
[0.52]: https://github.com/nichu42/boxviewer/compare/v0.51...v0.52
[0.51]: https://github.com/nichu42/boxviewer/compare/v0.50...v0.51
[0.50]: https://github.com/nichu42/boxviewer/compare/v0.45...v0.50
[0.45]: https://github.com/nichu42/boxviewer/compare/0.43...v0.45
[0.43]: https://github.com/nichu42/boxviewer/compare/v0.42...0.43
[0.42]: https://github.com/nichu42/boxviewer/compare/v0.41...v0.42
[0.41]: https://github.com/nichu42/boxviewer/compare/v0.40...v0.41
[0.40]: https://github.com/nichu42/boxviewer/compare/v0.30...v0.40
[0.30]: https://github.com/nichu42/boxviewer/compare/v0.10...v0.30
[0.10]: https://github.com/nichu42/boxviewer/releases/tag/v0.10
