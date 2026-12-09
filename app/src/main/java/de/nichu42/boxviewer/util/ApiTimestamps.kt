package de.nichu42.boxviewer.util

/**
 * Timestamp handling for openSenseMap payloads.
 *
 * The API is not consistent about timestamp shapes:
 * - Box detail / `updatedAt`: `"2026-12-09T12:41:32.032Z"` (ISO-8601, `T` separator).
 * - Sensor history (`GET /boxes/{id}/data/{sensor}`): `"2026-12-09 12:41:32.032+00"`
 *   (space separator, optional millis, `+00` offset instead of `Z`).
 *
 * All parsing/formatting in the app funnels through here so a new server-side
 * variant only needs to be added in one place instead of failing silently
 * (empty chart labels, "never updated") at several call sites.
 */
object ApiTimestamps {

    private val parseFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss.SSSX",
        "yyyy-MM-dd HH:mm:ssX",
        "yyyy-MM-dd HH:mm:ss.SSS",
        "yyyy-MM-dd HH:mm:ss"
    )

    /** Parses any known openSenseMap timestamp shape, or null when unparseable. */
    fun parse(ts: String?): java.util.Date? {
        if (ts == null || ts.length < 19) return null
        for (format in parseFormats) {
            try {
                val sdf = java.text.SimpleDateFormat(format, java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                    isLenient = true
                }
                val parsed = sdf.parse(ts)
                if (parsed != null) return parsed
            } catch (_: Exception) {
            }
        }
        return null
    }

    /**
     * Normalizes a timestamp to canonical UTC `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`.
     * Already-canonical values pass through untouched; unparseable values are
     * returned as-is so callers degrade exactly as before (no new crashes).
     */
    fun normalizeToIsoUtc(ts: String?): String? {
        if (ts == null) return null
        if (ts.contains("T")) return ts
        val parsed = parse(ts) ?: return ts
        return try {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            sdf.format(parsed)
        } catch (_: Exception) {
            ts
        }
    }
}
