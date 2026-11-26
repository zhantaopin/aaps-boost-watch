package app.aaps.implementation.bgannouncer

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.speech.tts.TextToSpeech
import app.aaps.core.data.model.GV
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.bgannouncer.BgVoiceAnnouncer
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.rawRes
import app.aaps.implementation.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 血糖高低语音播报（Android only）。见 [BgVoiceAnnouncer]。
 *
 * 设计取舍：
 * - 高低判定复用概览页高/低标记（[UnitDoubleKey.OverviewHighMark] / [OverviewLowMark]），
 *   一套阈值，不新增设置项。
 * - 按新值时间戳去重 + 10 分钟新鲜度门槛：启动重放/补同步的旧值不播报。
 * - 播报按 [IntKey.BgAnnouncerRepeatCount] 连播 N 次；同一时刻只跑一次播报序列，
 *   新值到来时旧序列被取消（最新的值才是要紧的）。
 * - 走 USAGE_ALARM 音频属性（闹钟流）：音量跟随闹钟音量，系统勿扰模式下自动静音，
 *   不做 DND 覆盖——这是轻量提醒，不是紧急报警。
 * - TTS 引擎不可用/语言缺失时静默跳过 TTS（记日志），其余方式照常。
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class BgVoiceAnnouncerImpl(
    private val aapsLogger: AAPSLogger,
    private val context: Context,
    private val preferences: Preferences,
    private val profileUtil: ProfileUtil,
    private val rh: ResourceHelper,
    private val persistenceLayer: PersistenceLayer
) : BgVoiceAnnouncer {

    private var scope: CoroutineScope? = null
    private var announceJob: Job? = null
    private var lastAnnouncedTimestamp = 0L

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsFailed = false

    override fun start() {
        if (scope != null) return
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = newScope
        initTts()
        persistenceLayer.observeChanges(GV::class)
            .collectResilient(newScope, aapsLogger, LTag.CORE) { gvList -> onNewGlucose(gvList) }
        aapsLogger.info(LTag.CORE, "BgVoiceAnnouncer started")
    }

    override fun stop() {
        scope?.cancel()
        scope = null
        announceJob?.cancel() // invokeOnCancellation 停掉在播的声音
        announceJob = null
        releaseTts()
        lastAnnouncedTimestamp = 0L
        aapsLogger.info(LTag.CORE, "BgVoiceAnnouncer stopped")
    }

    internal fun onNewGlucose(gvList: List<GV>) {
        val latest = gvList.maxByOrNull { it.timestamp } ?: return
        // 去重：只处理比上次已播报更新的值（observeChanges 会对同一事务重发）
        if (latest.timestamp <= lastAnnouncedTimestamp) return
        lastAnnouncedTimestamp = latest.timestamp
        val plan = AnnouncePlanner.plan(
            valueInUnits = profileUtil.fromMgdlToUnits(latest.value),
            highMark = preferences.get(UnitDoubleKey.OverviewHighMark),
            lowMark = preferences.get(UnitDoubleKey.OverviewLowMark),
            ttsEnabled = preferences.get(BooleanKey.BgAnnouncerTts),
            alarmSoundEnabled = preferences.get(BooleanKey.BgAnnouncerAlarmSound),
            customMusicEnabled = preferences.get(BooleanKey.BgAnnouncerCustomMusic),
            repeats = preferences.get(IntKey.BgAnnouncerRepeatCount)
        ) ?: return
        // 新鲜度门槛：启动重放、历史补同步的旧值不出声
        if (latest.timestamp < System.currentTimeMillis() - STALE_MAX_MS) {
            aapsLogger.debug(LTag.CORE, "BgVoiceAnnouncer skips stale BG from ${latest.timestamp}")
            return
        }
        val text = when (plan.direction) {
            AnnouncePlanner.Direction.HIGH -> rh.gs(R.string.bg_announcer_speak_high, profileUtil.fromMgdlToStringInUnits(latest.value))
            AnnouncePlanner.Direction.LOW -> rh.gs(R.string.bg_announcer_speak_low, profileUtil.fromMgdlToStringInUnits(latest.value))
        }
        val currentScope = scope ?: return
        // 新值到来时取消还在跑的上一轮（suspendCancellableCoroutine 的挂起点会响应取消）
        announceJob?.cancel()
        announceJob = currentScope.launch {
            announce(plan, text)
        }
    }

    private suspend fun announce(plan: AnnouncePlanner.Plan, text: String) {
        aapsLogger.info(LTag.CORE, "BgVoiceAnnouncer: ${plan.direction} x${plan.repeats} modes=${plan.modes}")
        repeat(plan.repeats) { round ->
            if (AnnouncePlanner.Mode.TTS in plan.modes) speak(text)
            if (AnnouncePlanner.Mode.ALARM_SOUND in plan.modes) playAlarmTone()
            if (AnnouncePlanner.Mode.CUSTOM_MUSIC in plan.modes) playCustomMusic()
            if (round < plan.repeats - 1) delay(REPEAT_PAUSE_MS)
        }
    }

    // ==== TTS ====

    private fun initTts() {
        if (tts != null || ttsFailed) return
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status != TextToSpeech.SUCCESS) {
                aapsLogger.warn(LTag.CORE, "BgVoiceAnnouncer: TTS init failed status=$status")
                ttsFailed = true
                tts = null
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            val result = engine.setLanguage(Locale.getDefault())
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                // 语言数据缺失时引擎通常仍能按内部默认语言发声，放行而不拦截播报
                aapsLogger.warn(LTag.CORE, "BgVoiceAnnouncer: TTS language ${Locale.getDefault()} result=$result")
            }
            ttsReady = true
            aapsLogger.info(LTag.CORE, "BgVoiceAnnouncer: TTS ready")
        }
    }

    private fun speak(text: String) {
        val engine = tts
        if (!ttsReady || engine == null) {
            aapsLogger.warn(LTag.CORE, "BgVoiceAnnouncer: TTS not ready, skip speak")
            return
        }
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, UTTERANCE_ID)
    }

    private fun releaseTts() {
        ttsReady = false
        tts?.let {
            it.stop()
            it.shutdown()
        }
        tts = null
    }

    // ==== 提示音 / 自定义音乐 ====

    private fun alarmAttributes(contentType: Int): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(contentType)
            .build()

    /** 播放一次内置报警音，挂起直到播完（或出错）。 */
    private suspend fun playAlarmTone() {
        playOneShot { player ->
            player.setAudioAttributes(alarmAttributes(AudioAttributes.CONTENT_TYPE_SONIFICATION))
            player.setDataSource(context, Uri.parse("android.resource://${context.packageName}/${AlarmSound.ALARM.rawRes}"))
        }
    }

    /** 播放一次用户自选音频，挂起直到播完（或出错）。URI 失效时记日志跳过。 */
    private suspend fun playCustomMusic() {
        val uriString = preferences.get(StringNonKey.BgAnnouncerAudioUri)
        if (uriString.isBlank()) {
            aapsLogger.warn(LTag.CORE, "BgVoiceAnnouncer: custom music enabled but no audio chosen")
            return
        }
        val uri = Uri.parse(uriString)
        try {
            playOneShot { player ->
                player.setAudioAttributes(alarmAttributes(AudioAttributes.CONTENT_TYPE_MUSIC))
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    player.setDataSource(afd.fileDescriptor)
                } ?: throw IllegalStateException("openAssetFileDescriptor returned null for $uri")
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.CORE, "BgVoiceAnnouncer: cannot play custom music $uri", e)
        }
    }

    private fun playOneShot(prepare: (MediaPlayer) -> Unit) = suspendCancellableCoroutine { cont ->
        val player = MediaPlayer()
        var resumed = false
        fun finish(release: () -> Unit) {
            release()
            if (!resumed) {
                resumed = true
                cont.resume(Unit)
            }
        }
        // 播报序列被新值取消时立即停声并释放
        cont.invokeOnCancellation {
            try {
                player.stop()
            } catch (_: IllegalStateException) {
            }
            player.release()
        }
        try {
            prepare(player)
            player.prepare()
        } catch (e: Exception) {
            aapsLogger.error(LTag.CORE, "BgVoiceAnnouncer: prepare failed", e)
            finish { player.release() }
            return@suspendCancellableCoroutine
        }
        player.setOnCompletionListener { finish { it.release() } }
        player.setOnErrorListener { mp, what, extra ->
            aapsLogger.error(LTag.CORE, "BgVoiceAnnouncer: playback error what=$what extra=$extra")
            finish { mp.release() }
            true
        }
        player.start()
    }

    companion object {

        /** 超过这个时长的血糖值视为历史重放，不播报。 */
        val STALE_MAX_MS = T.mins(10).msecs()

        /** 连播两轮之间的间隔，给上一轮声音留出收尾。 */
        const val REPEAT_PAUSE_MS = 1500L

        const val UTTERANCE_ID = "bg-voice-announcer"
    }
}
