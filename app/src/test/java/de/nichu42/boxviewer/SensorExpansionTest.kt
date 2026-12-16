package de.nichu42.boxviewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import de.nichu42.boxviewer.ui.SenseBoxViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SensorExpansionTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun expandSensorAddsIdAndIsIdempotent() {
        val viewModel = SenseBoxViewModel(app)
        assertTrue(viewModel.expandedSensorIds.value.isEmpty())

        viewModel.expandSensor("sensor_temp")
        assertEquals(setOf("sensor_temp"), viewModel.expandedSensorIds.value)

        // A widget deep link (#61) must never collapse an already-expanded card.
        viewModel.expandSensor("sensor_temp")
        assertEquals(setOf("sensor_temp"), viewModel.expandedSensorIds.value)

        viewModel.expandSensor("virtual_aqi")
        assertEquals(setOf("sensor_temp", "virtual_aqi"), viewModel.expandedSensorIds.value)
    }

    @Test
    fun toggleSensorExpandedStillToggles() {
        val viewModel = SenseBoxViewModel(app)

        viewModel.toggleSensorExpanded("sensor_temp")
        assertEquals(setOf("sensor_temp"), viewModel.expandedSensorIds.value)

        viewModel.toggleSensorExpanded("sensor_temp")
        assertTrue(viewModel.expandedSensorIds.value.isEmpty())
    }
}
