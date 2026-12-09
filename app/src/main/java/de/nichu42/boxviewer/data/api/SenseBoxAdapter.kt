package de.nichu42.boxviewer.data.api

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter

/**
 * Tolerant parser for senseBox JSON in both openSenseMap shapes:
 *
 * - Detail (`GET /boxes/{id}`): `{ "_id": …, "currentLocation": {…}, "sensors": […] }`
 * - Compact list (`GET /boxes?near=…` / `?name=…`):
 *   `{ "id": …, "longitude": …, "latitude": …, "updatedAt": … }`
 *   with no `currentLocation` and no `sensors`.
 *
 * The strict `@JsonClass` adapter threw
 * `Required value 'id' (JSON name '_id') missing` for every compact result,
 * which broke location search (and name search). This adapter accepts both
 * `id` and `_id`, builds a [CurrentLocation] from flat coordinates when the
 * object form is absent, and defaults everything else so one short box can
 * never fail the whole list.
 */
class SenseBoxAdapter : JsonAdapter<SenseBox>() {

    private val measurementAdapter = MeasurementAdapter()

    override fun fromJson(reader: JsonReader): SenseBox? {
        if (reader.peek() == JsonReader.Token.NULL) {
            return reader.nextNull()
        }
        reader.beginObject()
        var id: String? = null
        var name: String? = null
        var description: String? = null
        var exposure: String? = null
        var model: String? = null
        var grouptagRaw: Any? = null
        var currentLocation: CurrentLocation? = null
        var sensors: List<Sensor>? = null
        var flatLongitude: Double? = null
        var flatLatitude: Double? = null
        var updatedAt: String? = null
        var lastMeasurementAt: String? = null

        while (reader.hasNext()) {
            when (reader.nextName()) {
                "_id", "id" -> id = readNextAsString(reader)
                "name" -> name = readNextAsString(reader)
                "description" -> description = readNextAsString(reader)
                "exposure" -> exposure = readNextAsString(reader)
                "model" -> model = readNextAsString(reader)
                "grouptag" -> grouptagRaw = readGrouptag(reader)
                "currentLocation" -> currentLocation = readCurrentLocation(reader)
                "sensors" -> sensors = readSensors(reader)
                "longitude", "lng", "lon" -> flatLongitude = readNextAsDouble(reader)
                "latitude", "lat" -> flatLatitude = readNextAsDouble(reader)
                "updatedAt" -> updatedAt = readNextAsString(reader)
                "lastMeasurementAt" -> lastMeasurementAt = readNextAsString(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        val resolvedId = id
            ?: throw JsonDataException("Required value 'id' (JSON name '_id') missing")
        val location = currentLocation
            ?: if (flatLongitude != null && flatLatitude != null) {
                CurrentLocation(
                    type = "Point",
                    coordinates = listOf(flatLongitude, flatLatitude)
                )
            } else {
                null
            }

        return SenseBox(
            id = resolvedId,
            name = name ?: "senseBox",
            description = description,
            exposure = exposure,
            model = model,
            grouptagRaw = grouptagRaw,
            currentLocation = location,
            sensors = sensors,
            updatedAt = updatedAt,
            lastMeasurementAt = lastMeasurementAt
        )
    }

    private fun readGrouptag(reader: JsonReader): Any? {
        return when (reader.peek()) {
            JsonReader.Token.NULL -> {
                reader.nextNull<Any>()
                null
            }
            JsonReader.Token.STRING -> reader.nextString()
            JsonReader.Token.BEGIN_ARRAY -> {
                val tags = mutableListOf<String>()
                reader.beginArray()
                while (reader.hasNext()) {
                    readNextAsString(reader)?.let { tags.add(it) }
                }
                reader.endArray()
                tags
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    private fun readCurrentLocation(reader: JsonReader): CurrentLocation? {
        if (reader.peek() == JsonReader.Token.NULL) {
            reader.nextNull<Any>()
            return null
        }
        if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var type: String? = null
        var coordinates: List<Double>? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "type" -> type = readNextAsString(reader)
                "coordinates" -> coordinates = readDoubleArray(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (coordinates == null) return null
        return CurrentLocation(type = type, coordinates = coordinates)
    }

    private fun readDoubleArray(reader: JsonReader): List<Double>? {
        if (reader.peek() == JsonReader.Token.NULL) {
            reader.nextNull<Any>()
            return null
        }
        if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) {
            reader.skipValue()
            return null
        }
        val out = mutableListOf<Double>()
        reader.beginArray()
        while (reader.hasNext()) {
            readNextAsDouble(reader)?.let { out.add(it) }
        }
        reader.endArray()
        return out
    }

    private fun readSensors(reader: JsonReader): List<Sensor>? {
        if (reader.peek() == JsonReader.Token.NULL) {
            reader.nextNull<Any>()
            return null
        }
        if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) {
            reader.skipValue()
            return null
        }
        val out = mutableListOf<Sensor>()
        reader.beginArray()
        while (reader.hasNext()) {
            try {
                readSensor(reader)?.let { out.add(it) }
            } catch (_: Exception) {
                // One malformed sensor must not fail the whole box.
                if (reader.peek() != JsonReader.Token.END_ARRAY) {
                    try {
                        reader.skipValue()
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }
        reader.endArray()
        return out
    }

    private fun readSensor(reader: JsonReader): Sensor? {
        if (reader.peek() == JsonReader.Token.NULL) {
            reader.nextNull<Any>()
            return null
        }
        if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var id: String? = null
        var title: String? = null
        var unit: String? = null
        var sensorType: String? = null
        var lastMeasurement: Measurement? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "_id", "id" -> id = readNextAsString(reader)
                "title" -> title = readNextAsString(reader)
                "unit" -> unit = readNextAsString(reader)
                "sensorType" -> sensorType = readNextAsString(reader)
                "lastMeasurement" -> lastMeasurement = readMeasurement(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return Sensor(
            id = id,
            title = title ?: "Sensor",
            unit = unit,
            sensorType = sensorType,
            lastMeasurement = lastMeasurement
        )
    }

    private fun readMeasurement(reader: JsonReader): Measurement? {
        return try {
            measurementAdapter.fromJson(reader)
        } catch (_: Exception) {
            try {
                reader.skipValue()
            } catch (_: Exception) {
            }
            null
        }
    }

    private fun readNextAsString(reader: JsonReader): String? {
        return when (reader.peek()) {
            JsonReader.Token.STRING -> reader.nextString()
            JsonReader.Token.NUMBER -> {
                val d = reader.nextDouble()
                if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
            }
            JsonReader.Token.BOOLEAN -> reader.nextBoolean().toString()
            JsonReader.Token.NULL -> {
                reader.nextNull<Any>()
                null
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    private fun readNextAsDouble(reader: JsonReader): Double? {
        return when (reader.peek()) {
            JsonReader.Token.NUMBER -> reader.nextDouble()
            JsonReader.Token.STRING -> reader.nextString().toDoubleOrNull()
            JsonReader.Token.NULL -> {
                reader.nextNull<Any>()
                null
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    override fun toJson(writer: JsonWriter, value: SenseBox?) {
        if (value == null) {
            writer.nullValue()
            return
        }
        writer.beginObject()
        writer.name("_id").value(value.id)
        writer.name("name").value(value.name)
        writer.name("description").value(value.description)
        writer.name("exposure").value(value.exposure)
        writer.name("model").value(value.model)
        value.currentLocation?.let { loc ->
            writer.name("currentLocation").beginObject()
            writer.name("type").value(loc.type)
            writer.name("coordinates").beginArray()
            loc.coordinates?.forEach { writer.value(it) }
            writer.endArray()
            writer.endObject()
        }
        value.sensors?.let { sensors ->
            writer.name("sensors").beginArray()
            for (sensor in sensors) {
                writer.beginObject()
                writer.name("_id").value(sensor.id)
                writer.name("title").value(sensor.title)
                writer.name("unit").value(sensor.unit)
                writer.name("sensorType").value(sensor.sensorType)
                writer.name("lastMeasurement")
                measurementAdapter.toJson(writer, sensor.lastMeasurement)
                writer.endObject()
            }
            writer.endArray()
        }
        writer.name("updatedAt").value(value.updatedAt)
        writer.name("lastMeasurementAt").value(value.lastMeasurementAt)
        writer.endObject()
    }
}
