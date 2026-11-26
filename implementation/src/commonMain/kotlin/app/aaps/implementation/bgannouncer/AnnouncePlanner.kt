package app.aaps.implementation.bgannouncer

/**
 * 血糖语音播报的纯判定逻辑：给一个新血糖值和当前设置，决定要不要播报、向哪个方向、
 * 用哪些方式、重复几次。
 *
 * 故意不带任何 Android 类型：高低判定复用概览页的 OverviewHighMark/OverviewLowMark
 * （与主页血糖颜色同一套阈值，单位为用户当前单位），这样 JVM 单测可以直接覆盖，
 * 不需要 Robolectric。
 */
object AnnouncePlanner {

    enum class Mode { TTS, ALARM_SOUND, CUSTOM_MUSIC }

    enum class Direction(val isHigh: Boolean) {
        HIGH(true),
        LOW(false)
    }

    data class Plan(
        val direction: Direction,
        val modes: Set<Mode>,
        val repeats: Int
    )

    /**
     * @param valueInUnits 新血糖值，用户当前单位（mmol/L 或 mg/dl）
     * @param highMark 概览页高标记（同单位）
     * @param lowMark 概览页低标记（同单位）
     * @param repeats 播报重复次数，越界钳制到 1..5（与偏好键的 min/max 一致）
     * @return null 表示不播报：值在范围内，或没有启用任何播报方式
     */
    fun plan(
        valueInUnits: Double,
        highMark: Double,
        lowMark: Double,
        ttsEnabled: Boolean,
        alarmSoundEnabled: Boolean,
        customMusicEnabled: Boolean,
        repeats: Int
    ): Plan? {
        val direction = when {
            valueInUnits > highMark -> Direction.HIGH
            valueInUnits < lowMark -> Direction.LOW
            else -> return null
        }
        val modes = buildSet {
            if (ttsEnabled) add(Mode.TTS)
            if (alarmSoundEnabled) add(Mode.ALARM_SOUND)
            if (customMusicEnabled) add(Mode.CUSTOM_MUSIC)
        }
        if (modes.isEmpty()) return null
        return Plan(direction = direction, modes = modes, repeats = repeats.coerceIn(1, 5))
    }
}
