package de.nichu42.boxviewer.data.api

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter

/**
 * Lenient `List<SenseBox>` parser: a single malformed box must never fail a
 * whole search again. Unparseable items are skipped and counted; the count is
 * exposed via [lastSkipped] (best-effort diagnostic read by the repository's
 * API log, not precise per-call accounting under concurrency).
 *
 * Resync strategy: each element is parsed from a buffered [JsonReader.peekJson]
 * copy while the original reader only ever does `hasNext` / `skipValue` /
 * `endArray`, so a failure can never leave it mid-object.
 */
class BoxListAdapter(
    private val itemAdapter: SenseBoxAdapter = SenseBoxAdapter()
) : JsonAdapter<List<SenseBox>>() {

    companion object {
        @Volatile
        var lastSkipped: Int = 0
            private set
    }

    override fun fromJson(reader: JsonReader): List<SenseBox> {
        if (reader.peek() == JsonReader.Token.NULL) {
            reader.nextNull<Any>()
            lastSkipped = 0
            return emptyList()
        }
        val out = mutableListOf<SenseBox>()
        var skipped = 0
        reader.beginArray()
        while (reader.hasNext()) {
            val peeked = reader.peekJson()
            try {
                val box = itemAdapter.fromJson(peeked)
                if (box != null) out.add(box) else skipped++
            } catch (_: Exception) {
                skipped++
            }
            try {
                reader.skipValue()
            } catch (_: Exception) {
                break
            }
        }
        try {
            reader.endArray()
        } catch (_: Exception) {
            // Best effort; return what we have.
        }
        lastSkipped = skipped
        return out
    }

    override fun toJson(writer: JsonWriter, value: List<SenseBox>?) {
        if (value == null) {
            writer.nullValue()
            return
        }
        writer.beginArray()
        for (box in value) {
            itemAdapter.toJson(writer, box)
        }
        writer.endArray()
    }
}
