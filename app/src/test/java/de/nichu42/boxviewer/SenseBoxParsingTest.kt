package de.nichu42.boxviewer

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import de.nichu42.boxviewer.data.api.BoxListAdapter
import de.nichu42.boxviewer.data.api.MeasurementAdapter
import de.nichu42.boxviewer.data.api.SenseBox
import de.nichu42.boxviewer.data.api.SenseBoxAdapter
import de.nichu42.boxviewer.data.api.StatsAdapter
import de.nichu42.boxviewer.util.ApiTimestamps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenseBoxParsingTest {

    private val moshi = Moshi.Builder()
        .add(SenseBox::class.java, SenseBoxAdapter())
        .add(
            Types.newParameterizedType(List::class.java, SenseBox::class.java),
            BoxListAdapter()
        )
        .add(
            Types.newParameterizedType(List::class.java, String::class.java),
            StatsAdapter()
        )
        .add(de.nichu42.boxviewer.data.api.Measurement::class.java, MeasurementAdapter())
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val boxListType = Types.newParameterizedType(List::class.java, SenseBox::class.java)
    private val statsType = Types.newParameterizedType(List::class.java, String::class.java)

    @Test
    fun compactNearResultParses() {
        val json = """[{
            "id": "615f2940c031ff001b117978",
            "name": "Futurium Fahrrad senseBox #1",
            "model": "custom",
            "exposure": "mobile",
            "description": null,
            "longitude": 13.3721563,
            "latitude": 52.523931,
            "updatedAt": "2022-03-30T11:25:43.948Z"
        }]"""
        val adapter = moshi.adapter<List<SenseBox>>(boxListType)
        val boxes = adapter.fromJson(json)!!
        assertEquals(1, boxes.size)
        val box = boxes[0]
        assertEquals("615f2940c031ff001b117978", box.id)
        assertEquals("Futurium Fahrrad senseBox #1", box.name)
        assertNotNull(box.currentLocation)
        assertEquals(13.3721563, box.currentLocation!!.longitude, 1e-9)
        assertEquals(52.523931, box.currentLocation!!.latitude, 1e-9)
        assertEquals("2022-03-30T11:25:43.948Z", box.updatedAt)
        assertNull(box.sensors)
    }

    @Test
    fun detailResultParses() {
        val json = """{
            "_id": "615f2940c031ff001b117978",
            "name": "Futurium Fahrrad senseBox #1",
            "description": "desc",
            "exposure": "mobile",
            "model": "custom",
            "grouptag": ["Futurium 2021"],
            "currentLocation": {"type": "Point", "coordinates": [13.3721563, 52.523931]},
            "sensors": [{
                "_id": "615f2940c031ff001b117979",
                "title": "Temperatur",
                "unit": "°C",
                "sensorType": "HDC1080",
                "lastMeasurement": {"value": "21.5", "createdAt": "2022-03-30T11:25:43.948Z"}
            }],
            "updatedAt": "2022-03-30T11:25:43.948Z"
        }"""
        val adapter = moshi.adapter(SenseBox::class.java)
        val box = adapter.fromJson(json)!!
        assertEquals("615f2940c031ff001b117978", box.id)
        assertEquals(1, box.sensors!!.size)
        assertEquals("Temperatur", box.sensors!![0].title)
        assertEquals("21.5", box.sensors!![0].lastMeasurement!!.value)
        assertEquals(listOf("Futurium 2021"), box.grouptagRaw)
    }

    @Test
    fun oneMalformedBoxDoesNotFailList() {
        val json = """[
            {"name": "nameless, id missing"},
            {"id": "615f2940c031ff001b117978", "name": "good", "longitude": 13.3, "latitude": 52.5}
        ]"""
        val adapter = moshi.adapter<List<SenseBox>>(boxListType)
        val boxes = adapter.fromJson(json)!!
        assertEquals(1, boxes.size)
        assertEquals("615f2940c031ff001b117978", boxes[0].id)
        assertEquals(1, BoxListAdapter.lastSkipped)
    }

    @Test
    fun sensorHistoryTimeAliasParses() {
        // Shape returned by GET /boxes/{id}/data/{sensor}: "time", not "createdAt",
        // space separator and +00 offset instead of "T...Z".
        val json = """{"value": 99.9, "time": "2026-12-09 12:41:32.032+00"}"""
        val adapter = moshi.adapter(de.nichu42.boxviewer.data.api.Measurement::class.java)
        val m = adapter.fromJson(json)!!
        assertEquals("99.9", m.value)
        assertNotNull(m.createdAt)
        assertTrue(m.createdAt!!.contains("T"))
        // The normalized timestamp must be parseable by the shared parser.
        assertNotNull(ApiTimestamps.parse(m.createdAt))
    }

    @Test
    fun statsParseStringsAndNumbers() {
        val adapter = moshi.adapter<List<String>>(statsType)
        assertEquals(
            listOf("17K", "3.8B", "6.7K"),
            adapter.fromJson("""["17K","3.8B","6.7K"]""")
        )
        assertEquals(
            listOf("17251", "3796115836", "6718"),
            adapter.fromJson("""[17251,3796115836,6718]""")
        )
    }

    @Test
    fun apiTimestampsParseBothShapes() {
        assertNotNull(ApiTimestamps.parse("2026-12-09T12:41:32.032Z"))
        assertNotNull(ApiTimestamps.parse("2026-12-09 12:41:32.032+00"))
        assertNotNull(ApiTimestamps.parse("2026-12-09 12:41:32+00"))
        assertNull(ApiTimestamps.parse(null))
        assertNull(ApiTimestamps.parse("garbage"))
    }

    @Test
    fun missingIdStillThrowsForSingleBox() {
        val json = """{"name": "nameless"}"""
        val adapter = moshi.adapter(SenseBox::class.java)
        try {
            adapter.fromJson(json)
            throw AssertionError("expected JsonDataException")
        } catch (e: com.squareup.moshi.JsonDataException) {
            assertNotNull(e.message)
        }
    }
}
