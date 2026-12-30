package com.lifehub.app.host.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lifehub.app.MainActivity
import com.lifehub.app.R
import com.lifehub.app.core.AppLog
import com.lifehub.app.host.overlay.HostOverlayManager
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 宿主通用后台环境音与计时播放控制器。
 *
 * - 支持 6 种纯离线实时合成白噪音（细雨 / 雷雨 / 壁炉 / 咖啡馆 / 海浪 / 林间微风）+ 机械表嘀嗒声；
 * - 支持同时叠加播放用户导入的任意本地音频（循环混音 + 独立音量）；
 * - 支持前台服务通知栏显示实时倒计时，息屏或切后台时持续播放白噪音并在到点时播放原生提示铃声。
 */
object HostAmbientAudioManager {

    @Serializable
    data class CustomTrackSpec(
        val id: String,
        val name: String = "",
        val volume: Float = 0f,
    )

    @Serializable
    data class MixRequest(
        val masterMuted: Boolean = false,
        val masterVolume: Float = 0.85f,
        val builtin: Map<String, Float> = emptyMap(),
        val custom: List<CustomTrackSpec> = emptyList(),
    )

    @Serializable
    data class TimerSyncRequest(
        val running: Boolean = false,
        val phase: String = "focus",
        val title: String = "",
        val subtitle: String = "",
        val endEpochMs: Long = 0L,
        val autoRingKind: String = "bell",
        val nextPhase: String = "",
        val nextDurationSec: Int = 0,
        val nextTitle: String = "",
        val nextSubtitle: String = "",
        val nextRingKind: String = "ding",
        val nextOverlayEmoji: String = "",
        val nextOverlaySubtitle: String = "",
        val nextOverlayAccentColor: String = "",
        val nextOverlayBgColor: String = "",
    )

    @Serializable
    data class AudioStateSnapshot(
        val playing: Boolean,
        val masterMuted: Boolean,
        val running: Boolean,
        val phase: String,
        val endEpochMs: Long,
        val completedFocusAtMs: Long = 0L,
    )

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activePluginId: String = ""

    @Volatile
    private var currentMix: MixRequest = MixRequest()

    @Volatile
    private var currentTimer: TimerSyncRequest = TimerSyncRequest()

    @Volatile
    private var lastRungEndEpochMs: Long = 0L

    @Volatile
    private var lastCompletedFocusAtMs: Long = 0L

    private val controlThread = HandlerThread("LifeHub-AmbientControl").apply { start() }
    private val controlHandler = Handler(controlThread.looper)
    private val chimeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LifeHub-AmbientChime").apply { isDaemon = true }
    }

    // 以下字段仅在 controlHandler 单线程内读写，彻底消除并发竞态与幽灵 MediaPlayer。
    private var synthToken: AtomicBoolean? = null
    @Volatile
    private var activeSynthTrack: AudioTrack? = null
    private val customPlayers = HashMap<String, MediaPlayer>()
    private val customVolumes = HashMap<String, Float>()
    private var tickerScheduled = false
    private var focusRequest: AudioFocusRequest? = null
    private var mutedByTransientFocusLoss = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        val ctx = appContext ?: return@OnAudioFocusChangeListener
        controlHandler.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    mutedByTransientFocusLoss = false
                    if (!currentMix.masterMuted && hasActiveAudio()) {
                        currentMix = currentMix.copy(masterMuted = true)
                        applyPlaybackStateLocked(ctx)
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (!currentMix.masterMuted && hasActiveAudio()) {
                        mutedByTransientFocusLoss = true
                        currentMix = currentMix.copy(masterMuted = true)
                        applyPlaybackStateLocked(ctx)
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (mutedByTransientFocusLoss && currentMix.masterMuted) {
                        mutedByTransientFocusLoss = false
                        currentMix = currentMix.copy(masterMuted = false)
                        applyPlaybackStateLocked(ctx)
                    }
                }
            }
        }
    }

    private fun updateAudioFocusLocked(context: Context, wantAudio: Boolean) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        if (wantAudio) {
            if (focusRequest != null) return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = req
            }
        } else {
            focusRequest?.let { req ->
                runCatching { am.abandonAudioFocusRequest(req) }
                focusRequest = null
            }
        }
    }

    internal fun muteForBecomingNoisy(context: Context) {
        val appCtx = context.applicationContext
        controlHandler.post {
            if (!currentMix.masterMuted && hasActiveAudio()) {
                mutedByTransientFocusLoss = false
                currentMix = currentMix.copy(masterMuted = true)
                applyPlaybackStateLocked(appCtx)
            }
        }
    }

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val ctx = appContext ?: run {
                tickerScheduled = false
                return
            }
            val timer = currentTimer
            val now = System.currentTimeMillis()
            if (timer.running && timer.endEpochMs > 0L && now >= timer.endEpochMs) {
                if (lastRungEndEpochMs != timer.endEpochMs) {
                    lastRungEndEpochMs = timer.endEpochMs
                    playChime(ctx, timer.autoRingKind.ifBlank { "bell" })
                    if (timer.phase == "focus") {
                        lastCompletedFocusAtMs = now
                    }
                }
                if (timer.nextPhase.isNotBlank() && timer.nextDurationSec > 0) {
                    val nextEnd = now + timer.nextDurationSec * 1000L
                    currentTimer = TimerSyncRequest(
                        running = true,
                        phase = timer.nextPhase,
                        title = timer.nextTitle.ifBlank { timer.title },
                        subtitle = timer.nextSubtitle.ifBlank { timer.subtitle },
                        endEpochMs = nextEnd,
                        autoRingKind = timer.nextRingKind.ifBlank { "ding" },
                    )
                    // 后台自动切到休息阶段时，同步把悬浮窗无缝切换为咖啡休息态。
                    HostOverlayManager.applyAutoTransition(
                        pluginId = activePluginId,
                        emoji = timer.nextOverlayEmoji,
                        subtitle = timer.nextOverlaySubtitle,
                        endEpochMs = nextEnd,
                        running = true,
                        accentColor = timer.nextOverlayAccentColor,
                        bgColor = timer.nextOverlayBgColor,
                    )
                } else {
                    currentTimer = timer.copy(running = false)
                }
            }
            if (shouldKeepServiceAlive()) {
                HostAmbientAudioService.updateNotificationInProcess(ctx)
                controlHandler.postDelayed(this, 1000L)
            } else {
                tickerScheduled = false
                HostAmbientAudioService.stop(ctx)
            }
        }
    }

    fun updateMix(context: Context, pluginId: String, mixJson: String) {
        val appCtx = context.applicationContext
        val parsed = runCatching { json.decodeFromString<MixRequest>(mixJson) }.getOrNull() ?: return
        controlHandler.post {
            appContext = appCtx
            activePluginId = pluginId
            currentMix = parsed
            applyPlaybackStateLocked(appCtx)
        }
    }

    fun syncTimer(context: Context, pluginId: String, timerJson: String) {
        val appCtx = context.applicationContext
        val parsed = runCatching { json.decodeFromString<TimerSyncRequest>(timerJson) }.getOrNull() ?: return
        controlHandler.post {
            appContext = appCtx
            activePluginId = pluginId
            if (parsed.endEpochMs != currentTimer.endEpochMs) {
                lastRungEndEpochMs = 0L
            }
            currentTimer = parsed
            applyPlaybackStateLocked(appCtx)
        }
    }

    fun toggleMute(context: Context) {
        val appCtx = context.applicationContext
        controlHandler.post {
            appContext = appCtx
            currentMix = currentMix.copy(masterMuted = !currentMix.masterMuted)
            applyPlaybackStateLocked(appCtx)
        }
    }

    fun stopCustomTrack(context: Context, pluginId: String, trackId: String) {
        val appCtx = context.applicationContext
        controlHandler.post {
            val key = "$pluginId:$trackId"
            customPlayers.remove(key)?.let { mp ->
                runCatching {
                    mp.stop()
                    mp.release()
                }
            }
            customVolumes.remove(key)
            if (activePluginId == pluginId) {
                currentMix = currentMix.copy(custom = currentMix.custom.filterNot { it.id == trackId })
                applyPlaybackStateLocked(appCtx)
            }
        }
    }

    fun stopForPlugin(context: Context, pluginId: String) {
        val appCtx = context.applicationContext
        controlHandler.post {
            val prefix = "$pluginId:"
            customPlayers.keys.filter { it.startsWith(prefix) }.forEach { key ->
                customPlayers.remove(key)?.let { mp ->
                    runCatching {
                        mp.stop()
                        mp.release()
                    }
                }
                customVolumes.remove(key)
            }
            if (activePluginId == pluginId) {
                currentMix = MixRequest()
                currentTimer = TimerSyncRequest()
                stopSynthLocked()
                controlHandler.removeCallbacks(tickerRunnable)
                tickerScheduled = false
                HostAmbientAudioService.stop(appCtx)
            }
        }
    }

    fun stopAll(context: Context) {
        val appCtx = context.applicationContext
        controlHandler.post {
            appContext = appCtx
            currentMix = MixRequest()
            currentTimer = TimerSyncRequest()
            stopSynthLocked()
            stopAllCustomPlayersLocked()
            controlHandler.removeCallbacks(tickerRunnable)
            tickerScheduled = false
            HostAmbientAudioService.stop(appCtx)
        }
    }

    internal fun onServiceDestroyed() {
        controlHandler.post {
            appContext?.let { updateAudioFocusLocked(it, false) }
            mutedByTransientFocusLoss = false
            currentMix = MixRequest()
            currentTimer = TimerSyncRequest()
            stopSynthLocked()
            stopAllCustomPlayersLocked()
            controlHandler.removeCallbacks(tickerRunnable)
            tickerScheduled = false
        }
    }

    fun getStateJson(): String {
        val snap = AudioStateSnapshot(
            playing = hasActiveAudio(),
            masterMuted = currentMix.masterMuted,
            running = currentTimer.running,
            phase = currentTimer.phase,
            endEpochMs = currentTimer.endEpochMs,
            completedFocusAtMs = lastCompletedFocusAtMs,
        )
        return runCatching { json.encodeToString(snap) }.getOrDefault("{}")
    }

    internal fun buildNotificationCopy(): Pair<String, String> {
        val timer = currentTimer
        val now = System.currentTimeMillis()
        val title = if (timer.running && timer.endEpochMs > now) {
            val remSec = ((timer.endEpochMs - now + 500L) / 1000L).coerceAtLeast(0L)
            val mm = remSec / 60L
            val ss = remSec % 60L
            val prefix = timer.title.ifBlank {
                if (timer.phase == "break") "Break Time" else "番茄钟专注中"
            }
            "$prefix · %02d:%02d".format(mm, ss)
        } else {
            timer.title.ifBlank { "环境音播放中" }
        }

        val activeNames = buildList {
            if (!currentMix.masterMuted) {
                currentMix.builtin.forEach { (key, vol) ->
                    if (vol > 0.01f) {
                        builtinLabel(key)?.let(::add)
                    }
                }
                currentMix.custom.forEach { spec ->
                    if (spec.volume > 0.01f) {
                        add(spec.name.ifBlank { "自定义音频" })
                    }
                }
            }
        }
        val subtitle = when {
            currentMix.masterMuted -> "环境音已静音 · 点按返回"
            activeNames.isNotEmpty() -> "正在播放：" + activeNames.take(3).joinToString(" + ")
            timer.subtitle.isNotBlank() -> timer.subtitle
            else -> "点按返回 LifeHub"
        }
        return title to subtitle
    }

    internal fun isMuted(): Boolean = currentMix.masterMuted

    fun playChime(context: Context, kind: String) {
        appContext = context.applicationContext
        chimeExecutor.execute {
            runCatching {
                val sampleRate = 44100
                val samples = when (kind.lowercase()) {
                    "ding" -> synthesizeCoffeeDing(sampleRate)
                    "click" -> synthesizeMechanicalClick(sampleRate)
                    else -> synthesizeTomatoBell(sampleRate)
                }
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(samples.size * 2)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(samples, 0, samples.size)
                track.play()
                val durationMs = (samples.size * 1000L / sampleRate) + 90L
                Thread.sleep(durationMs)
                runCatching {
                    track.stop()
                    track.release()
                }
            }
        }
    }

    private fun applyPlaybackStateLocked(context: Context) {
        val wantAudio = hasActiveAudio()
        updateAudioFocusLocked(context, wantAudio)

        val wantSynth = !currentMix.masterMuted &&
            currentMix.masterVolume > 0.01f &&
            currentMix.builtin.values.any { it > 0.01f }
        if (wantSynth) {
            startSynthLocked()
        } else {
            stopSynthLocked()
        }

        syncCustomPlayersLocked(context)

        if (shouldKeepServiceAlive()) {
            HostAmbientAudioService.ensureStarted(context)
            HostAmbientAudioService.updateNotificationInProcess(context)
            if (!tickerScheduled) {
                tickerScheduled = true
                controlHandler.postDelayed(tickerRunnable, 1000L)
            }
        } else {
            controlHandler.removeCallbacks(tickerRunnable)
            tickerScheduled = false
            HostAmbientAudioService.stop(context)
        }
    }

    private fun hasActiveAudio(): Boolean {
        if (currentMix.masterMuted || currentMix.masterVolume <= 0.01f) return false
        return currentMix.builtin.values.any { it > 0.01f } ||
            currentMix.custom.any { it.volume > 0.01f }
    }

    private fun shouldKeepServiceAlive(): Boolean =
        hasActiveAudio() || (currentTimer.running && currentTimer.endEpochMs > System.currentTimeMillis())

    private fun syncCustomPlayersLocked(context: Context) {
        val plugin = activePluginId
        val master = if (currentMix.masterMuted) 0f else currentMix.masterVolume.coerceIn(0f, 1f)
        val desired = currentMix.custom
            .filter { it.id.isNotBlank() && it.volume * master > 0.01f }
            .associateBy { "$plugin:${it.id}" }

        val toRemove = customPlayers.keys.filter { it !in desired.keys }
        toRemove.forEach { key ->
            customPlayers.remove(key)?.let { mp ->
                runCatching {
                    mp.stop()
                    mp.release()
                }
            }
            customVolumes.remove(key)
        }

        desired.forEach { (key, spec) ->
            val effectiveVol = (spec.volume * master).coerceIn(0f, 1f)
            val existing = customPlayers[key]
            if (existing != null) {
                if (customVolumes[key] != effectiveVol) {
                    runCatching { existing.setVolume(effectiveVol, effectiveVol) }
                    customVolumes[key] = effectiveVol
                }
            } else {
                val file: File = PluginUserMediaStore.resolveById(context, plugin, spec.id) ?: return@forEach
                runCatching {
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build(),
                        )
                        setDataSource(file.absolutePath)
                        isLooping = true
                        prepare()
                        setVolume(effectiveVol, effectiveVol)
                        start()
                    }
                    customPlayers[key] = mp
                    customVolumes[key] = effectiveVol
                }.onFailure { error ->
                    AppLog.event(
                        AppLog.Category.PLUGIN,
                        "ambient_custom_play_failed id=${spec.id} error=${error.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    private fun stopAllCustomPlayersLocked() {
        customPlayers.values.forEach { mp ->
            runCatching {
                mp.stop()
                mp.release()
            }
        }
        customPlayers.clear()
        customVolumes.clear()
    }

    private fun startSynthLocked() {
        if (synthToken?.get() == true) return
        val token = AtomicBoolean(true)
        synthToken = token
        val thread = Thread({
            val sampleRate = 44100
            val frameSamples = 2048
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(frameSamples * 4)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()

            if (track == null || !token.get()) {
                runCatching { track?.release() }
                token.set(false)
                return@Thread
            }

            activeSynthTrack = track
            val pcm = ShortArray(frameSamples * 2)
            val engine = AmbientSynthEngine(sampleRate)
            runCatching {
                track.play()
                while (token.get()) {
                    val mix = currentMix
                    val master = if (mix.masterMuted) 0f else mix.masterVolume.coerceIn(0f, 1f)
                    engine.render(pcm, frameSamples, mix.builtin, master)
                    if (!token.get()) break
                    track.write(pcm, 0, pcm.size)
                }
            }
            if (activeSynthTrack === track) {
                activeSynthTrack = null
            }
            runCatching {
                track.stop()
                track.release()
            }
        }, "LifeHub-AmbientSynth")
        thread.priority = Thread.NORM_PRIORITY + 1
        thread.start()
    }

    private fun stopSynthLocked() {
        synthToken?.set(false)
        synthToken = null
        val track = activeSynthTrack
        activeSynthTrack = null
        if (track != null) {
            runCatching {
                track.pause()
                track.flush()
            }
        }
    }

    private fun builtinLabel(key: String): String? = when (key) {
        "rain" -> "细雨"
        "thunder" -> "雷雨"
        "fireplace" -> "壁炉"
        "cafe" -> "咖啡馆"
        "waves" -> "海浪"
        "forest" -> "林风"
        "tick" -> "机械嘀嗒"
        else -> null
    }

    /** 经典实体机械番茄钟双频铜铃声（约 1.15 秒）。 */
    private fun synthesizeTomatoBell(sampleRate: Int): ShortArray {
        val count = (sampleRate * 1.15).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val strike = if (t < 0.42) {
                val mod = 0.55 + 0.45 * sin(2.0 * PI * 22.0 * t)
                mod * exp(-t * 2.2)
            } else {
                exp(-(t - 0.42) * 4.5) * 0.65
            }
            val tone =
                sin(2.0 * PI * 1480.0 * t) * 0.45 +
                    sin(2.0 * PI * 2960.0 * t) * 0.28 +
                    sin(2.0 * PI * 4120.0 * t) * 0.16 +
                    sin(2.0 * PI * 5480.0 * t) * 0.08
            out[i] = (tanh(tone * strike * 1.35) * 26000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /** Break Time 咖啡杯见底时的清脆「叮」一声（约 0.9 秒）。 */
    private fun synthesizeCoffeeDing(sampleRate: Int): ShortArray {
        val count = (sampleRate * 0.95).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val env = (1.0 - exp(-t * 260.0)) * exp(-t * 4.2)
            val tone =
                sin(2.0 * PI * 1760.0 * t) * 0.52 +
                    sin(2.0 * PI * 3520.0 * t) * 0.28 +
                    sin(2.0 * PI * 5280.0 * t) * 0.12
            out[i] = (tone * env * 25000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /** 拧动机械番茄表盘时的极短棘轮「咔哒」声（28ms）。 */
    private fun synthesizeMechanicalClick(sampleRate: Int): ShortArray {
        val count = (sampleRate * 0.028).toInt()
        val out = ShortArray(count)
        val rng = Random(42)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 190.0)
            val body = sin(2.0 * PI * 1950.0 * t) * 0.55 + (rng.nextDouble() * 2.0 - 1.0) * 0.45
            out[i] = (body * env * 18000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }
}

/**
 * 实时纯离线立体声环境音合成引擎（粉红/棕噪滤波 + 物理包络）。
 */
private class AmbientSynthEngine(private val sampleRate: Int) {
    private val rng = Random(System.nanoTime())
    private var sampleIndex = 0L

    // 粉红滤波状态（左右声道独立营造空间感）
    private var b0L = 0.0; private var b1L = 0.0; private var b2L = 0.0
    private var b0R = 0.0; private var b1R = 0.0; private var b2R = 0.0
    private var brownL = 0.0; private var brownR = 0.0
    private var lpCafeL = 0.0; private var lpCafeR = 0.0
    private var lpForest = 0.0
    private var thunderEnv = 0.0
    private var crackleEnv = 0.0
    private var cracklePan = 0.5

    fun render(out: ShortArray, frames: Int, gains: Map<String, Float>, master: Float) {
        val vRain = (gains["rain"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val vThunder = (gains["thunder"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val vFire = (gains["fireplace"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val vCafe = (gains["cafe"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val vWaves = (gains["waves"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val vForest = (gains["forest"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val vTick = (gains["tick"] ?: 0f).coerceIn(0f, 1f).toDouble()
        val m = master.toDouble()

        for (i in 0 until frames) {
            val t = sampleIndex.toDouble() / sampleRate
            val wL = rng.nextDouble() * 2.0 - 1.0
            val wR = rng.nextDouble() * 2.0 - 1.0

            // 粉红噪声（Paul Kellet 轻量三阶近似）
            b0L = 0.99765 * b0L + wL * 0.0990460
            b1L = 0.96300 * b1L + wL * 0.2965164
            b2L = 0.57000 * b2L + wL * 1.0526913
            val pinkL = (b0L + b1L + b2L + wL * 0.1848) * 0.14

            b0R = 0.99765 * b0R + wR * 0.0990460
            b1R = 0.96300 * b1R + wR * 0.2965164
            b2R = 0.57000 * b2R + wR * 1.0526913
            val pinkR = (b0R + b1R + b2R + wR * 0.1848) * 0.14

            // 棕色低频底噪
            brownL = (brownL + 0.02 * wL) / 1.02
            brownR = (brownR + 0.02 * wR) / 1.02

            var left = 0.0
            var right = 0.0

            if (vRain > 0.005) {
                val drop = if (rng.nextDouble() < 0.0016) (rng.nextDouble() * 0.65) else 0.0
                left += (pinkL * 0.85 + wL * 0.09 + drop) * vRain * 0.72
                right += (pinkR * 0.85 + wR * 0.09 + drop * 0.6) * vRain * 0.72
            }

            if (vThunder > 0.005) {
                if (thunderEnv < 0.02 && rng.nextDouble() < 0.000012) {
                    thunderEnv = 0.85 + rng.nextDouble() * 0.35
                }
                thunderEnv *= 0.99992
                val rumble = (brownL * 2.4 + brownR * 2.4) * thunderEnv
                left += (pinkL * 0.75 + rumble) * vThunder * 0.78
                right += (pinkR * 0.75 + rumble * 0.92) * vThunder * 0.78
            }

            if (vFire > 0.005) {
                if (rng.nextDouble() < 0.00065) {
                    crackleEnv = 0.55 + rng.nextDouble() * 0.65
                    cracklePan = rng.nextDouble()
                }
                crackleEnv *= 0.965
                val crack = wL * crackleEnv * 0.95
                val hearthL = brownL * 2.1 + crack * cracklePan
                val hearthR = brownR * 2.1 + crack * (1.0 - cracklePan)
                left += hearthL * vFire * 0.82
                right += hearthR * vFire * 0.82
            }

            if (vCafe > 0.005) {
                lpCafeL += 0.08 * (pinkL - lpCafeL)
                lpCafeR += 0.08 * (pinkR - lpCafeR)
                val murmur = 0.75 + 0.25 * sin(2.0 * PI * 0.23 * t) * cos(2.0 * PI * 0.11 * t)
                left += lpCafeL * 1.45 * murmur * vCafe * 0.75
                right += lpCafeR * 1.45 * murmur * vCafe * 0.75
            }

            if (vWaves > 0.005) {
                val swell = 0.32 + 0.68 * (0.5 + 0.5 * sin(2.0 * PI * 0.11 * t))
                val foam = swell * swell
                left += (brownL * 1.8 * swell + pinkL * 0.85 * foam) * vWaves * 0.82
                right += (brownR * 1.8 * swell + pinkR * 0.85 * foam) * vWaves * 0.82
            }

            if (vForest > 0.005) {
                val breeze = 0.45 + 0.55 * sin(2.0 * PI * 0.08 * t + 0.7)
                lpForest += (0.04 + 0.06 * breeze) * ((pinkL + pinkR) * 0.5 - lpForest)
                left += (lpForest * 1.35 + pinkL * 0.25 * breeze) * vForest * 0.76
                right += (lpForest * 1.35 + pinkR * 0.25 * breeze) * vForest * 0.76
            }

            if (vTick > 0.005) {
                val phaseInSec = (sampleIndex % sampleRate).toDouble() / sampleRate
                if (phaseInSec < 0.018) {
                    val alt = if ((sampleIndex / sampleRate) % 2L == 0L) 1850.0 else 1520.0
                    val env = exp(-phaseInSec * 230.0)
                    val pulse = (sin(2.0 * PI * alt * phaseInSec) * 0.65 + wL * 0.35) * env * 0.45 * vTick
                    left += pulse
                    right += pulse
                }
            }

            val sL = (tanh(left * m) * 28000.0).toInt().coerceIn(-32767, 32767).toShort()
            val sR = (tanh(right * m) * 28000.0).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2] = sL
            out[i * 2 + 1] = sR
            sampleIndex++
        }
    }
}

/**
 * 宿主通用后台音频与倒计时前台服务（mediaPlayback 类型）。
 */
class HostAmbientAudioService : Service() {

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && context != null) {
                HostAmbientAudioManager.muteForBecomingNoisy(context)
            }
        }
    }
    private var noisyRegistered = false

    override fun onCreate() {
        super.onCreate()
        runCatching {
            ContextCompat.registerReceiver(
                this,
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyRegistered = true
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (noisyRegistered) {
            runCatching { unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        runningInForeground = false
        HostAmbientAudioManager.onServiceDestroyed()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_MUTE -> {
                HostAmbientAudioManager.toggleMute(this)
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                HostAmbientAudioManager.stopAll(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                return try {
                    ensureChannel(this)
                    val notification = buildNotification(this)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                    runningInForeground = true
                    START_NOT_STICKY
                } catch (error: Exception) {
                    runningInForeground = false
                    AppLog.event(
                        AppLog.Category.PLUGIN,
                        "ambient_foreground_start_failed error=${error.javaClass.simpleName}",
                    )
                    stopSelf()
                    START_NOT_STICKY
                }
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    companion object {
        const val ACTION_START = "com.lifehub.app.action.AMBIENT_START"
        const val ACTION_TOGGLE_MUTE = "com.lifehub.app.action.AMBIENT_TOGGLE_MUTE"
        const val ACTION_STOP = "com.lifehub.app.action.AMBIENT_STOP"
        const val CHANNEL_ID = "ambient_audio_timer"
        const val NOTIFICATION_ID = 0x1A2C

        @Volatile
        private var runningInForeground: Boolean = false

        fun ensureStarted(context: Context) {
            if (runningInForeground) return
            runCatching {
                val intent = Intent(context, HostAmbientAudioService::class.java)
                    .setAction(ACTION_START)
                ContextCompat.startForegroundService(context, intent)
            }
        }

        /** 直接在进程内刷新前台通知，避免息屏后每秒 startService 触发 Android 8+ 后台限制。 */
        fun updateNotificationInProcess(context: Context) {
            if (!runningInForeground) return
            runCatching {
                ensureChannel(context)
                val manager = context.getSystemService(NotificationManager::class.java) ?: return
                manager.notify(NOTIFICATION_ID, buildNotification(context))
            }
        }

        fun stop(context: Context) {
            runningInForeground = false
            runCatching {
                context.stopService(Intent(context, HostAmbientAudioService::class.java))
            }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "专注计时与环境音",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "后台白噪音播放与番茄钟倒计时常驻控制条"
                    setShowBadge(false)
                },
            )
        }

        private fun buildNotification(context: Context): Notification {
            val (title, text) = HostAmbientAudioManager.buildNotificationCopy()
            val openApp = PendingIntent.getActivity(
                context,
                10,
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val toggleMute = PendingIntent.getService(
                context,
                11,
                Intent(context, HostAmbientAudioService::class.java).setAction(ACTION_TOGGLE_MUTE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val stopIntent = PendingIntent.getService(
                context,
                12,
                Intent(context, HostAmbientAudioService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val muteLabel = if (HostAmbientAudioManager.isMuted()) "恢复声音" else "静音"
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp)
                .addAction(0, muteLabel, toggleMute)
                .addAction(0, "停止", stopIntent)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build()
        }
    }
}
