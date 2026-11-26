package app.aaps.implementation.bgannouncer

import app.aaps.implementation.bgannouncer.AnnouncePlanner.Direction
import app.aaps.implementation.bgannouncer.AnnouncePlanner.Mode
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class AnnouncePlannerTest {

    private fun plan(
        value: Double = 8.0,
        highMark: Double = 10.0,
        lowMark: Double = 4.0,
        tts: Boolean = true,
        alarm: Boolean = false,
        music: Boolean = false,
        repeats: Int = 1
    ): AnnouncePlanner.Plan? =
        AnnouncePlanner.plan(
            valueInUnits = value,
            highMark = highMark,
            lowMark = lowMark,
            ttsEnabled = tts,
            alarmSoundEnabled = alarm,
            customMusicEnabled = music,
            repeats = repeats
        )

    @Test
    fun `high value announces high`() {
        val result = plan(value = 10.5)
        assertThat(result).isNotNull()
        assertThat(result!!.direction).isEqualTo(Direction.HIGH)
    }

    @Test
    fun `low value announces low`() {
        val result = plan(value = 3.9)
        assertThat(result).isNotNull()
        assertThat(result!!.direction).isEqualTo(Direction.LOW)
    }

    @Test
    fun `value at the marks is in range and not announced`() {
        assertThat(plan(value = 10.0)).isNull()
        assertThat(plan(value = 4.0)).isNull()
    }

    @Test
    fun `value inside range is not announced`() {
        assertThat(plan(value = 7.0)).isNull()
    }

    @Test
    fun `no mode enabled means no announcement`() {
        assertThat(plan(value = 12.0, tts = false, alarm = false, music = false)).isNull()
    }

    @Test
    fun `only enabled modes are in the plan`() {
        val result = plan(value = 12.0, tts = true, alarm = true, music = false)!!
        assertThat(result.modes).containsExactly(Mode.TTS, Mode.ALARM_SOUND)
    }

    @Test
    fun `all modes enabled are combined`() {
        val result = plan(value = 12.0, tts = true, alarm = true, music = true)!!
        assertThat(result.modes).containsExactly(Mode.TTS, Mode.ALARM_SOUND, Mode.CUSTOM_MUSIC)
    }

    @Test
    fun `repeats pass through within bounds`() {
        assertThat(plan(value = 12.0, repeats = 3)!!.repeats).isEqualTo(3)
    }

    @Test
    fun `repeats clamped to 1..5`() {
        assertThat(plan(value = 12.0, repeats = 0)!!.repeats).isEqualTo(1)
        assertThat(plan(value = 12.0, repeats = -5)!!.repeats).isEqualTo(1)
        assertThat(plan(value = 12.0, repeats = 9)!!.repeats).isEqualTo(5)
    }

    @Test
    fun `direction isHigh flags match`() {
        assertThat(Direction.HIGH.isHigh).isTrue()
        assertThat(Direction.LOW.isHigh).isFalse()
    }
}
