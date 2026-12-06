package com.thaitrungtin.docthongbao.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.thaitrungtin.docthongbao.data.AudioChannelMode
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

enum class TtsVoiceState {
    CHECKING,
    READY_VIETNAMESE,
    FALLBACK_DEFAULT,
    MISSING_DATA,
    UNAVAILABLE
}

data class SpeechOptions(
    val rate: Float,
    val pitch: Float,
    val channelMode: AudioChannelMode
)

/**
 * Battery-friendly lazy TextToSpeech engine.
 * Initializes only when speech is needed and shuts itself down after IDLE_SHUTDOWN_MS of silence
 * so zero TTS resources remain bound in background.
 */
class VoiceSpeaker private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var isInitializing = false
    private var isReady = false
    private var currentVoiceState = TtsVoiceState.CHECKING
    private var focusRequest: AudioFocusRequest? = null
    private var focusChannelMode: AudioChannelMode? = null

    private data class QueuedSpeech(
        val text: String,
        val options: SpeechOptions,
        val flush: Boolean,
        val tag: String? = null
    )

    private val pendingInitQueue = ArrayDeque<QueuedSpeech>()
    private val activeUtterances = AtomicInteger(0)
    private val utteranceTags = mutableMapOf<String, String>()
    private var currentSpeakingUtteranceId: String? = null
    private val probeCallbacks = mutableListOf<(TtsVoiceState) -> Unit>()

    private val idleShutdownRunnable = Runnable {
        if (activeUtterances.get() <= 0 && pendingInitQueue.isEmpty()) {
            shutdownInternal()
        }
    }

    fun probeVietnameseVoice(callback: (TtsVoiceState) -> Unit) {
        mainHandler.post {
            if (isReady && tts != null) {
                callback(currentVoiceState)
                scheduleIdleShutdown()
                return@post
            }
            probeCallbacks.add(callback)
            ensureInitialized()
        }
    }

    fun speak(text: String, options: SpeechOptions, flush: Boolean = false, tag: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        mainHandler.post {
            mainHandler.removeCallbacks(idleShutdownRunnable)

            if (flush) {
                pendingInitQueue.clear()
                utteranceTags.clear()
                currentSpeakingUtteranceId = null
                tts?.stop()
                activeUtterances.set(0)
            }

            if (isReady && tts != null) {
                dispatchToTts(QueuedSpeech(clean, options, flush, tag))
            } else {
                // Keep bounded queue so bursts never grow unbounded while TTS warms up.
                if (pendingInitQueue.size >= MAX_QUEUE_SIZE) {
                    pendingInitQueue.removeFirst()
                }
                pendingInitQueue.addLast(QueuedSpeech(clean, options, flush, tag))
                ensureInitialized()
            }
        }
    }

    /**
     * Stops speech cleanly if the user swipes away or opens the notification currently queued/speaking.
     */
    fun stopIfTagMatches(tag: String) {
        if (tag.isEmpty()) return
        mainHandler.post {
            val iter = pendingInitQueue.iterator()
            while (iter.hasNext()) {
                if (iter.next().tag == tag) iter.remove()
            }
            val speakingId = currentSpeakingUtteranceId
            val isSpeakingThis = speakingId != null && utteranceTags[speakingId] == tag
            if (isSpeakingThis) {
                utteranceTags.clear()
                currentSpeakingUtteranceId = null
                tts?.stop()
                activeUtterances.set(0)
                abandonAudioFocus()
                scheduleIdleShutdown()
            }
        }
    }

    fun stop() {
        mainHandler.post {
            pendingInitQueue.clear()
            utteranceTags.clear()
            currentSpeakingUtteranceId = null
            tts?.stop()
            activeUtterances.set(0)
            abandonAudioFocus()
            scheduleIdleShutdown()
        }
    }

    fun shutdown() {
        mainHandler.post {
            pendingInitQueue.clear()
            shutdownInternal()
        }
    }

    private fun ensureInitialized() {
        if (isInitializing || (isReady && tts != null)) return
        isInitializing = true
        currentVoiceState = TtsVoiceState.CHECKING

        try {
            tts = TextToSpeech(appContext) { status ->
                mainHandler.post {
                    onTtsInitialized(status)
                }
            }
        } catch (_: Exception) {
            isInitializing = false
            isReady = false
            currentVoiceState = TtsVoiceState.UNAVAILABLE
            deliverProbeCallbacks()
            pendingInitQueue.clear()
        }
    }

    private fun onTtsInitialized(status: Int) {
        isInitializing = false
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            isReady = false
            currentVoiceState = TtsVoiceState.UNAVAILABLE
            shutdownInternal()
            deliverProbeCallbacks()
            pendingInitQueue.clear()
            return
        }

        currentVoiceState = configureVietnameseLocale(engine)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post { currentSpeakingUtteranceId = utteranceId }
            }

            override fun onDone(utteranceId: String?) {
                onUtteranceFinished(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onUtteranceFinished(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onUtteranceFinished(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                onUtteranceFinished(utteranceId)
            }
        })

        isReady = true
        deliverProbeCallbacks()

        if (pendingInitQueue.isEmpty()) {
            scheduleIdleShutdown()
            return
        }

        while (pendingInitQueue.isNotEmpty()) {
            dispatchToTts(pendingInitQueue.removeFirst())
        }
    }

    private fun configureVietnameseLocale(engine: TextToSpeech): TtsVoiceState {
        val viVn = Locale("vi", "VN")
        val vi = Locale("vi")

        val resVn = engine.setLanguage(viVn)
        if (resVn == TextToSpeech.LANG_AVAILABLE ||
            resVn == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            resVn == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
        ) {
            return TtsVoiceState.READY_VIETNAMESE
        }

        val resVi = engine.setLanguage(vi)
        if (resVi == TextToSpeech.LANG_AVAILABLE ||
            resVi == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            resVi == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
        ) {
            return TtsVoiceState.READY_VIETNAMESE
        }

        val missingData = resVn == TextToSpeech.LANG_MISSING_DATA ||
            resVi == TextToSpeech.LANG_MISSING_DATA
        // Keep device default locale as fallback so speech still works while warning the user.
        engine.setLanguage(Locale.getDefault())
        return if (missingData) TtsVoiceState.MISSING_DATA else TtsVoiceState.FALLBACK_DEFAULT
    }

    private fun dispatchToTts(item: QueuedSpeech) {
        val engine = tts ?: return
        if (activeUtterances.get() >= MAX_QUEUE_SIZE && !item.flush) {
            return
        }

        val attrs = buildAudioAttributes(item.options.channelMode)
        engine.setAudioAttributes(attrs)
        engine.setSpeechRate(item.options.rate)
        engine.setPitch(item.options.pitch)

        requestAudioFocusIfNeeded(attrs, item.options.channelMode)

        val streamType = when (item.options.channelMode) {
            AudioChannelMode.MEDIA -> AudioManager.STREAM_MUSIC
            AudioChannelMode.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
        }
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, streamType)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }

        val utteranceId = UUID.randomUUID().toString()
        if (item.tag != null) {
            utteranceTags[utteranceId] = item.tag
        }
        val queueMode = if (item.flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        activeUtterances.incrementAndGet()
        val result = engine.speak(item.text, queueMode, params, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            onUtteranceFinished(utteranceId)
        }
    }

    private fun onUtteranceFinished(utteranceId: String?) {
        mainHandler.post {
            if (utteranceId != null) {
                utteranceTags.remove(utteranceId)
                if (currentSpeakingUtteranceId == utteranceId) {
                    currentSpeakingUtteranceId = null
                }
            }
            val remaining = activeUtterances.decrementAndGet().coerceAtLeast(0)
            activeUtterances.set(remaining)
            if (remaining == 0 && pendingInitQueue.isEmpty()) {
                abandonAudioFocus()
                scheduleIdleShutdown()
            }
        }
    }

    private fun buildAudioAttributes(mode: AudioChannelMode): AudioAttributes {
        val usage = when (mode) {
            AudioChannelMode.MEDIA -> AudioAttributes.USAGE_MEDIA
            AudioChannelMode.NOTIFICATION -> AudioAttributes.USAGE_NOTIFICATION
        }
        return AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private fun requestAudioFocusIfNeeded(attrs: AudioAttributes, mode: AudioChannelMode) {
        if (focusRequest != null && focusChannelMode == mode) return
        abandonAudioFocus()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { /* transient ducking */ }
            .build()
        focusRequest = req
        focusChannelMode = mode
        audioManager.requestAudioFocus(req)
    }

    private fun abandonAudioFocus() {
        val req = focusRequest ?: return
        audioManager.abandonAudioFocusRequest(req)
        focusRequest = null
        focusChannelMode = null
    }

    private fun scheduleIdleShutdown() {
        mainHandler.removeCallbacks(idleShutdownRunnable)
        mainHandler.postDelayed(idleShutdownRunnable, IDLE_SHUTDOWN_MS)
    }

    private fun shutdownInternal() {
        mainHandler.removeCallbacks(idleShutdownRunnable)
        abandonAudioFocus()
        utteranceTags.clear()
        currentSpeakingUtteranceId = null
        activeUtterances.set(0)
        isReady = false
        isInitializing = false
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
            // Ignore shutdown errors on OEM engines
        } finally {
            tts = null
        }
    }

    private fun deliverProbeCallbacks() {
        if (probeCallbacks.isEmpty()) return
        val copy = probeCallbacks.toList()
        probeCallbacks.clear()
        for (cb in copy) {
            cb(currentVoiceState)
        }
    }

    companion object {
        private const val IDLE_SHUTDOWN_MS = 25_000L
        private const val MAX_QUEUE_SIZE = 5

        @Volatile
        private var instance: VoiceSpeaker? = null

        fun getInstance(context: Context): VoiceSpeaker {
            return instance ?: synchronized(this) {
                instance ?: VoiceSpeaker(context).also { instance = it }
            }
        }
    }
}
