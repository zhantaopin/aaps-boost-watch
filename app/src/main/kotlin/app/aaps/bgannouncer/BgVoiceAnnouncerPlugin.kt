package app.aaps.bgannouncer

import android.content.Context
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.bgannouncer.BgVoiceAnnouncer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.withCompose
import app.aaps.core.ui.compose.ComposeScreenContent
import app.aaps.core.ui.compose.icons.IcAnnouncement
import app.aaps.core.ui.compose.preference.PreferenceItem
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey as MetroIntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding

/**
 * 血糖高低语音播报（Android only）。核心逻辑在 implementation 模块的 BgVoiceAnnouncerImpl，
 * 这里只负责生命周期与设置界面：启用插件后，新血糖超出概览页高/低标记时按设置播报
 * （TTS 语音 / 内置报警音 / 自选音频，可组合，可设重复次数）。
 */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@MetroIntKey(500)
@SingleIn(AppScope::class)
@Inject
class BgVoiceAnnouncerPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    val preferences: Preferences,
    private val context: Context,
    private val bgVoiceAnnouncer: BgVoiceAnnouncer,
    notificationManager: NotificationManager
) : PluginBaseWithPreferences(
    pluginDescription = PluginDescription()
        .mainType(PluginType.GENERAL)
        .icon(IcAnnouncement)
        .pluginName(TextRef.AndroidRes(R.string.bg_announcer_plugin_name))
        .description(TextRef.AndroidRes(R.string.bg_announcer_plugin_description)),
    ownPreferences = listOf(
        BooleanKey.BgAnnouncerTts,
        BooleanKey.BgAnnouncerAlarmSound,
        BooleanKey.BgAnnouncerCustomMusic,
        IntKey.BgAnnouncerRepeatCount,
        StringNonKey.BgAnnouncerAudioUri
    ),
    aapsLogger, rh, preferences, notificationManager
) {

    override suspend fun onStart() {
        super.onStart()
        bgVoiceAnnouncer.start()
    }

    override suspend fun onStop() {
        bgVoiceAnnouncer.stop()
        super.onStop()
    }

    override fun getPreferenceScreenContent(): PreferenceItem = PreferenceSubScreenDef(
        key = "bg_announcer_settings",
        title = TextRef.AndroidRes(R.string.bg_announcer_plugin_name),
        items = listOf(
            BooleanKey.BgAnnouncerTts,
            BooleanKey.BgAnnouncerAlarmSound,
            BooleanKey.BgAnnouncerCustomMusic,
            // 音频选择需要 SAF 文件选择器（运行时点击 + Compose 屏幕），像 Boost 的传感器自检一样在运行时附加
            BgAnnouncerIntentKey.PickAudio.withCompose(
                ComposeScreenContent { onBack ->
                    BgAnnouncerAudioPickerScreen(preferences = preferences, onBack = onBack)
                }
            ),
            IntKey.BgAnnouncerRepeatCount
        ),
        icon = IcAnnouncement
    )
}

enum class BgAnnouncerIntentKey(
    override val key: String,
    override val title: TextRef,
    override val summary: TextRef? = null,
    override val preferenceType: PreferenceType = PreferenceType.CLICK
) : IntentPreferenceKey {

    PickAudio(
        key = "bg_announcer_pick_audio",
        title = TextRef.AndroidRes(R.string.bg_announcer_pick_audio),
        summary = TextRef.AndroidRes(R.string.bg_announcer_pick_audio_summary)
    )
}
