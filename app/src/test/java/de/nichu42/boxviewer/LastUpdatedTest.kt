package de.nichu42.boxviewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import de.nichu42.boxviewer.data.api.Measurement
import de.nichu42.boxviewer.data.api.SenseBox
import de.nichu42.boxviewer.data.api.Sensor
import de.nichu42.boxviewer.ui.SenseBoxViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LastUpdatedTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val viewModel = SenseBoxViewModel(app)

    private fun box(
        sensors: List<Sensor>?,
        updatedAt: String? = "2026-12-07T14:35:23.531Z",
        lastMeasurementAt: String? = null
    ) = SenseBox(
        id = "62f77dc305b75c001bb659fc",
        name = "KesselWetter",
        description = null,
        exposure = "outdoor",
        model = "custom",
        grouptagRaw = null,
        currentLocation = null,
        sensors = sensors,
        updatedAt = updatedAt,
        lastMeasurementAt = lastMeasurementAt
    )

    @Test
    fun compactResultUpdatedAtIsNotMeasurementFreshness() {
        val compact = box(sensors = null)
        assertNull(viewModel.getBoxLastUpdatedDate(compact))
    }

    @Test
    fun detailSensorTimestampOverridesEarlierCompactCacheEntry() {
        val compact = box(sensors = null)
        assertNull(viewModel.getBoxLastUpdatedDate(compact))

        val detail = box(
            sensors = listOf(
                Sensor(
                    id = "sensor_pm25",
                    title = "PM2.5",
                    unit = "µg/m³",
                    sensorType = "SDS 011",
                    lastMeasurement = Measurement(
                        value = "6.4",
                        createdAt = "2026-12-15T13:31:10.767Z"
                    )
                )
            )
        )
        val lastUpdated = viewModel.getBoxLastUpdatedDate(detail)
        assertNotNull(lastUpdated)
        assertEquals(1797341470767L, lastUpdated!!.time)
    }
}
