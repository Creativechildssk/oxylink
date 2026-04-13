package com.oxylink.app.processing

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class SignalProcessorTest {

    @Test
    fun `detects bpm around 72 with synthetic sine`() {
        val processor = SignalProcessor()
        val bpmTarget = 72.0
        val freqHz = bpmTarget / 60.0
        val frameRate = 30.0 // fps
        val dtMs = (1000.0 / frameRate).toLong()

        var ts = 0L
        repeat(360) { // 12 seconds of data
            val tSec = ts / 1000.0
            val signal = 128 + 20 * sin(2 * PI * freqHz * tSec) + Random.nextDouble(-2.0, 2.0)
            processor.consumeValues(signal, ts)
            ts += dtMs
        }

        val result = processor.consumeValues(128.0, ts)
        assertTrue("Result should not be null", result != null)
        val (bpm, confidence) = result!!
        assertTrue("BPM near target", bpm in (67f..77f))
        assertTrue("Confidence decent", confidence > 0.4f)
    }
}