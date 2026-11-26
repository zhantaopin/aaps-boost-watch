package app.aaps.core.interfaces.bgannouncer

/**
 * 血糖高低语音播报（Android only）。
 *
 * 当新血糖值超出概览页的高/低标记时，按用户设置播报：
 * - TTS 语音（"血糖 12.5，偏高"）
 * - 内置报警提示音
 * - 用户自选的音频文件（自定义音乐）
 *
 * 高低判定复用 [app.aaps.core.keys.UnitDoubleKey.OverviewHighMark] / [OverviewLowMark]，
 * 与概览页血糖颜色同一套阈值。
 *
 * 生命周期由 app 模块的 BgVoiceAnnouncerPlugin 驱动：插件启用时 [start]，
 * 停用时 [stop]。start 重复调用安全。
 */
interface BgVoiceAnnouncer {

    /** 开始订阅新血糖数据并按设置播报。 */
    fun start()

    /** 停止订阅，释放 TTS 与播放器资源。 */
    fun stop()
}
