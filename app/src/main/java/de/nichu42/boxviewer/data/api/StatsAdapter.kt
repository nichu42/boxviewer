package de.nichu42.boxviewer.data.api

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter

/**
 * Lenient `List<String>` parser for `GET /stats`.
 *
 * With `?human=true` the API returns strings (`["17K","3.8B","6.7K"]`); without
 * it (or after a server-side change) it returns numbers (`[17251,...]`), which
 * would crash Moshi's strict string adapter. Numbers are coerced to plain
 * strings (`3796115836`, never `3.796115836E9`).
 */
class StatsAdapter : JsonAdapter<List<String>>() {

    override fun fromJson(reader: JsonReader): List<String> {
        if (reader.peek() == JsonReader.Token.NULL) {
            reader.nextNull<Any>()
            return emptyList()
        }
        val out = mutableListOf<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            when (reader.peek()) {
                JsonReader.Token.STRING -> out.add(reader.nextString())
                JsonReader.Token.NUMBER -> out.add(reader.nextDouble().toPlainString())
                JsonReader.Token.BOOLEAN -> out.add(reader.nextBoolean().toString())
                JsonReader.Token.NULL -> {
                    reader.nextNull<Any>()
                }
                else -> reader.skipValue()
            }
        }
        reader.endArray()
        return out
    }

    /**
     * Renders a JSON number without scientific notation: integral counts stay
     * exact (`3796115836`, never `3.796115836E9`); fractional values keep
     * their plain representation.
     */
    private fun Double.toPlainString(): String {
        return try {
            if (this == this.toLong().toDouble()) {
                this.toLong().toString()
            } else {
                this.toBigDecimal().toPlainString()
            }
        } catch (_: Exception) {
            this.toString()
        }
    }

    override fun toJson(writer: JsonWriter, value: List<String>?) {
        if (value == null) {
            writer.nullValue()
            return
        }
        writer.beginArray()
        for (s in value) writer.value(s)
        writer.endArray()
    }
}
