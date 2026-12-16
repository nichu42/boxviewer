# BoxViewer

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/boxviewer_white_bg.webp" alt="BoxViewer Logo" width="220" style="border-radius: 36px;" />
</p>

<p align="center">
  <b>A beautiful, modern, privacy-first openSenseMap Android client.</b>
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=de.nichu42.boxviewer"><img src="https://img.shields.io/badge/Google_Play-Get_it_on-412991?style=for-the-badge&logo=google-play&logoColor=white" alt="Google Play" /></a>
  <a href="https://github.com/nichu42/boxviewer/releases"><img src="https://img.shields.io/badge/GitHub-Download_APK-181717?style=for-the-badge&logo=github&logoColor=white" alt="GitHub Download APK" /></a>
  <a href="https://obtainium.imranr.dev/"><img src="https://img.shields.io/badge/Obtainium-Compatible-purple?style=for-the-badge&logo=obtainium&logoColor=white" alt="Obtainium Compatible" /></a>
</p>

<p align="center">
  <a href="https://www.gnu.org/licenses/gpl-3.0"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square" alt="License: GPL v3" /></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Platform-Android-green.svg?style=flat-square" alt="Platform" /></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-Compose-orange.svg?style=flat-square" alt="Kotlin Compose" /></a>
</p>

---

<!-- web:intro-start -->
**BoxViewer** is an open-source Android app for exploring live environmental data from [openSenseMap](https://opensensemap.org) — a worldwide network of citizen-run weather stations and air-quality sensors (senseBoxes).

Find nearby stations, check real-time temperature, air quality, and weather trends, and pin customizable widgets right to your home screen — all in a clean, ad-free, privacy-respecting app.
<!-- web:intro-end -->

## ✨ Key Features

<!-- web:features-start -->
*   **📊 Your Personal Dashboard**: Save your favorite stations and choose exactly which measurements (Temperature, Humidity, UV, PM2.5, Air Pressure, and more) appear at a glance.
*   **📱 Customizable Home Widgets**: Put live sensor readings right on your home screen with adaptive Material You colors, adjustable text & icon sizes (up to 200%), compact single-row layouts, color-coded values, quick reconfiguration on Android 12+, and one-tap jumps from a widget reading straight to its trend chart.
*   **📈 Interactive Trend Charts**: Expand any sensor to view its recent history, then tap or slide your finger across the graph to inspect exact values and timestamps along the timeline. Want a longer look back? *Explore history* opens a dedicated view with presets from 24 hours to a year, plus custom date ranges — longer periods are automatically averaged (hourly or daily) so downloads stay fast and light.
*   **🌬️ Built-in Air Quality Index (AQI)**: Check air quality using six international standards (US EPA, UK DAQI, EU EAQI, Canada AQHI, India, China), including a 12-hour NowCast summary calculated right on your device.
*   **🔍 Easy Station Discovery**: Find public senseBoxes by name, station ID, city/address search, or your current GPS location, with filters for distance and active stations.
*   **🌡️ Your Preferred Units**: Switch between °C/°F/K for temperature, hPa/mbar/Pa/inHg/mmHg for pressure, and m/s, km/h, mph, or knots for wind — converted instantly on your phone.
*   **🌐 9 Languages**: Available in English, German, Czech, Spanish, French, Hungarian, Italian, Dutch, and Polish.
*   **🔗 Easy Sharing**: Share any station via QR code or a short link that opens directly in BoxViewer.
*   **🔋 Battery-Friendly**: Smart local caching and wake-on-unlock widget updates keep your readings fresh without draining your battery or overloading openSenseMap.
*   **🛡️ Privacy-First & De-Googled Friendly**: Works without Google Play Services (great for GrapheneOS, CalyxOS, and LineageOS) with zero tracking, ads, or analytics. Address search uses your device's built-in geocoder with an OpenStreetMap fallback; see the Privacy Policy for details.
*   **🔤 Adjustable Text Size**: Scale text across the entire app (60%–200%) independently of your system font size — handy on phones, tablets, foldables, and car displays.
*   **🛠️ Optional Troubleshooting Logs**: If something goes wrong, you can opt in to save local diagnostic logs and share them manually when reporting a bug — nothing is ever sent in the background.
<!-- web:features-end -->

---

## 📥 Download & Install

<!-- web:download-start -->
BoxViewer runs on Android 7.0 and newer and is available on Google Play, GitHub Releases, and Obtainium.

### ▶️ Google Play Store
<a href="https://play.google.com/store/apps/details?id=de.nichu42.boxviewer">
  <img alt="Get it on Google Play" src="metadata/badges/badge_google_play.png" height="80" />
</a>

*   **Stable Release**: Install the latest tested version from the **[Google Play Store](https://play.google.com/store/apps/details?id=de.nichu42.boxviewer)**.
*   **Open Testing (Beta)**: Join the beta right on Google Play if you'd like to try new features early.

### 📦 Direct Download & GitHub Releases
<a href="https://github.com/nichu42/boxviewer/releases">
  <img alt="Get it on GitHub" src="metadata/badges/badge_github.png" height="80" />
</a>

Prefer to install the app directly? Grab an APK from **[GitHub Releases](https://github.com/nichu42/boxviewer/releases)**:
*   **Latest Releases**: Stable versions recommended for everyday use.
*   **Pre-Releases**: Early test builds published alongside the Google Play beta.

### 🔄 Automatic Updates with Obtainium
<a href="obtainium://add/https%3A%2F%2Fgithub.com%2Fnichu42%2Fboxviewer">
  <img alt="Get it on Obtainium" src="metadata/badges/badge_obtainium.png" height="80" />
</a>

Tap the button above to add BoxViewer straight to **[Obtainium](https://obtainium.imranr.dev/)** — everything is pre-filled and ready to confirm. Don't have Obtainium yet? You can grab it at **[obtainium.imranr.dev](https://obtainium.imranr.dev/)**.

Once added, Obtainium keeps BoxViewer up to date automatically from GitHub Releases (including pre-releases if you turn them on).
<!-- web:download-end -->

---

## ☕ Support the Developer

<!-- web:support-start -->
BoxViewer is built and maintained as a free, open-source project. If you enjoy using it and would like to support its development, a coffee or small donation is always appreciated:

<p align="left">
  <a href="https://ko-fi.com/nichu42"><img src="https://img.shields.io/badge/Support_on_Ko--fi-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white" alt="Support on Ko-fi" /></a>
  <a href="https://liberapay.com/nichu42"><img src="https://img.shields.io/badge/Donate_via_Liberapay-F6C915?style=for-the-badge&logo=liberapay&logoColor=black" alt="Donate via Liberapay" /></a>
</p>
<!-- web:support-end -->

---

## 🌍 Data, Maps & Attribution

<!-- web:attribution-start -->

### 📡 openSenseMap
BoxViewer displays live environmental data from **openSenseMap**, an open-data platform for citizen-run weather and air-quality stations around the world.

*   **What is openSenseMap?**: Started as a research project at the University of Münster in Germany, openSenseMap has grown into one of the largest community sensor networks in the world — letting schools, universities, scientists, and hobbyists share live measurements like temperature, humidity, and air quality freely as Open Data.
*   **Who runs it?**: The platform is run by **openSenseLab gGmbH**, a non-profit organization in Münster, Germany, focused on open environmental data and education.
*   **Support Open Data**: openSenseMap is free to use and relies on community support and donations to stay online:
    *   **Explore**: [opensensemap.org](https://opensensemap.org)
    *   **Build a station**: [sensebox.de](https://sensebox.de)
    *   **Source code**: [sensebox/openSenseMap](https://github.com/sensebox/openSenseMap) · [sensebox/openSenseMap-API](https://github.com/sensebox/openSenseMap-API)
    *   **Donate**: [Donate via Betterplace](https://www.betterplace.org/en/projects/89947-opensensemap-org-the-free-map-for-environmental-data)

### 📍 Address Search & Location Labels
To look up city names and let you search by address without relying on Google Play Services, BoxViewer uses open-source OpenStreetMap services as a fallback:
*   **Photon**: A privacy-friendly OpenStreetMap search service run by **[komoot GmbH](https://www.komoot.com)** in Berlin, Germany.
*   **Nominatim**: An open-source OpenStreetMap search service run by the **[OpenStreetMap Foundation](https://osmfoundation.org)**.

Thank you to the **OpenStreetMap contributors** whose map data makes location search possible.

📄 **Full Credits & Licenses**: See **[CREDITS.md](CREDITS.md)** for the complete list of libraries, data sources, and artwork credits.
<!-- web:attribution-end -->

---

## 🍃 Air Quality Index (AQI)

<!-- web:aqi-start -->

BoxViewer includes a built-in Air Quality Index calculator supporting six international standards:
1. **US EPA AQI**: 0–500 scale (United States)
2. **UK DAQI (DEFRA)**: 1–10 scale (United Kingdom)
3. **European EAQI**: Descriptive air quality bands (European Union)
4. **Canada AQHI**: 1–10+ health risk scale (Canada, PM2.5-based)
5. **India AQI**: 0–500 scale (India)
6. **China AQI**: 0–500 scale (China)

### ⚙️ How it Works

*   **Automatic AQI Card**: Whenever a station measures fine particulate matter (PM2.5 and/or PM10), BoxViewer adds an **"Air Quality Index"** card automatically. If both PM2.5 and PM10 are available, it shows the stricter (higher-risk) rating.
*   **Instant Reading**: Your dashboard and widgets show the current air quality right now, converted to whichever AQI standard you prefer.
*   **12-Hour NowCast**: Tap to expand the AQI card and BoxViewer calculates a 12-hour **NowCast** summary — a weighted rolling average that smooths out brief spikes so you can see the broader trend.
*   **Your Choice of Standard**: Switch between all six standards anytime under **Settings → AQI Standard**.
<!-- web:aqi-end -->

---

## 🌐 Help Translate BoxViewer

<!-- web:translation-start -->

Want to improve a translation or add your language? Translations live right here in the repository — just open a Pull Request. See [CONTRIBUTING.md](./CONTRIBUTING.md#translations--localization) for a quick guide.
<!-- web:translation-end -->

---

<details>
<summary>🛠️ <b>Technical Architecture & Tech Stack (For Developers)</b></summary>
<br>

BoxViewer follows modern Android architecture practices (MVVM / Clean Architecture) with a clear separation between data, networking, and UI layers.

*   **UI Framework**: [Jetpack Compose](https://developer.android.com/jetcompose) with Material 3 and type-safe Compose Navigation.
*   **Architecture**: `ViewModel` + `StateFlow` + structured coroutines (`lifecycleScope`, `collectAsStateWithLifecycle`).
*   **Local Storage**: [Room](https://developer.android.com/training/data-storage/room) (KSP) for saved stations, widget configs, and offline sensor caching.
*   **Networking**: [Retrofit 3](https://square.github.io/retrofit/), [OkHttp 5](https://square.github.io/okhttp/), and [Moshi](https://github.com/square/moshi) for the openSenseMap API.
*   **Async**: Kotlin [Coroutines](https://kotlinlang.org/docs/coroutines-overview.html) & [Flow](https://kotlinlang.org/docs/flow.html).
*   **QR Codes**: [ZXing Core](https://github.com/zxing/zxing) for on-device QR generation.
*   **Testing**: [Robolectric](https://robolectric.org/) JVM tests and [Roborazzi](https://github.com/takahirom/roborazzi) screenshot regression tests.
</details>

---

## 📜 License & Privacy

**Copyright (C) 2026 nichu42 and contributors**

BoxViewer is free, open-source software licensed under the **GNU General Public License v3.0** (GPLv3).

To learn how BoxViewer handles location permissions and optional local diagnostic logs, read the [Privacy Policy](PRIVACY.md).

---

## ⚠️ Disclaimer

<!-- web:disclaimer-start -->
*BoxViewer is an independent open-source project and is not affiliated with, endorsed by, or connected to openSenseMap (openSenseLab gGmbH) or senseBox (Reedu GmbH & Co. KG).*
<!-- web:disclaimer-end -->
