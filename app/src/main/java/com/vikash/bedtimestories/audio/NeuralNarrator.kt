package com.vikash.bedtimestories.audio

import android.content.Context
import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.vikash.bedtimestories.data.Lang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

/**
 * A storyteller. [engine] names what reads it ("kokoro" for the bundled English
 * voices, or [SYSTEM_VOICE] for the phone's own voice), [sid] picks the speaker
 * inside it, and [pace] is the speed that sounds like calm bedtime reading.
 * [sampleRate] is the rate the audio is played at; above the model's own 24 kHz it
 * raises the voice's pitch.
 */
data class StoryVoice(
    val name: String,
    val blurb: String,
    val lang: Lang,
    val engine: String,
    val sid: Int,
    val sampleRate: Int,
    val pace: Float,
    /**
     * Which recordings this voice has (see [RecordedStory]): "achernar" or "algieba" for
     * [RECORDED_VOICE], and for the English storytellers their own name, since the traditional
     * tales were recorded ahead of time with them (tools/narration/render_kokoro.py). Phones
     * that voice a sentence more slowly than it is read would otherwise pause before each one.
     */
    val recording: String? = null,
)

/** The engine name for voices that are read by the phone's built-in text-to-speech. */
const val SYSTEM_VOICE = "system"

/**
 * The engine name for storytellers that were retired (Meera and Raghav, the offline Hindi voices
 * of 1.2.0, and Nicole, Poppy and Teddy in English). Their places in [STORY_VOICES] are kept
 * because saved choices are positions in it; a saved choice of one moves to the voice whose
 * recordings are named in its [StoryVoice.recording].
 */
const val RETIRED_VOICE = "retired"

/** The engine name for storytellers whose stories were recorded ahead of time (see [RecordedStory]). */
const val RECORDED_VOICE = "recorded"

private fun recorded(name: String, blurb: String, lang: Lang, voice: String) =
    StoryVoice(name, blurb, lang, RECORDED_VOICE, 0, 24_000, 1f, voice)

private fun retired(name: String, lang: Lang, successor: String) =
    StoryVoice(name, "", lang, RETIRED_VOICE, 0, 24_000, 1f, successor)

val STORY_VOICES = listOf(
    StoryVoice("Bella", "Warm and bright", Lang.EN, "kokoro", 1, 24_000, 0.72f, "bella"),
    // Nicole, retired in 1.3.1 with Poppy and Teddy: the tales are recorded with three voices.
    retired("Nicole", Lang.EN, "bella"),
    StoryVoice("Emma", "Gentle, British", Lang.EN, "kokoro", 7, 24_000, 0.72f, "emma"),
    StoryVoice("George", "Calm, grandfatherly", Lang.EN, "kokoro", 9, 24_000, 0.72f, "george"),
    // Only English has a bundled voice whose licence allows this app to ship it;
    // every other language is read by the phone's own text-to-speech voice.
    StoryVoice("फ़ोन की आवाज़", "आपके फ़ोन की हिन्दी आवाज़", Lang.HI, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("फोनचा आवाज", "तुमच्या फोनमधील मराठी आवाज", Lang.MR, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("ફોનનો અવાજ", "તમારા ફોનનો ગુજરાતી અવાજ", Lang.GU, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("போன் குரல்", "உங்கள் தொலைபேசியின் தமிழ்க் குரல்", Lang.TA, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("ఫోన్ స్వరం", "మీ ఫోన్‌లోని తెలుగు స్వరం", Lang.TE, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("ফোনের কণ্ঠ", "আপনার ফোনের বাংলা কণ্ঠ", Lang.BN, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("ಫೋನ್ ಧ್ವನಿ", "ನಿಮ್ಮ ಫೋನ್‌ನ ಕನ್ನಡ ಧ್ವನಿ", Lang.KN, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("ഫോണിന്റെ ശബ്ദം", "നിങ്ങളുടെ ഫോണിലെ മലയാളം ശബ്ദം", Lang.ML, SYSTEM_VOICE, 0, 0, 1f),
    StoryVoice("ਫ਼ੋਨ ਦੀ ਆਵਾਜ਼", "ਤੁਹਾਡੇ ਫ਼ੋਨ ਦੀ ਪੰਜਾਬੀ ਆਵਾਜ਼", Lang.PA, SYSTEM_VOICE, 0, 0, 1f),
    // Poppy and Teddy, the children's voices (Bella and Sarah played faster), retired in 1.3.1.
    retired("Poppy", Lang.EN, "bella"),
    retired("Teddy", Lang.EN, "george"),
    // Meera and Raghav, retired in 1.3.1: Tara and Arjun read Hindi better (see RETIRED_VOICE).
    retired("मीरा", Lang.HI, "achernar"),
    retired("राघव", Lang.HI, "algieba"),
    // Real voices, recorded ahead of time (Google Chirp 3 HD: Achernar and Algieba, chosen in a
    // blind listening test). They read the traditional tales in every Indian language; a story is
    // downloaded the first time it is played and then works offline.
    recorded("तारा", "कोमल, प्यारी आवाज़", Lang.HI, "achernar"),
    recorded("अर्जुन", "धीमी, अपनेपन भरी आवाज़", Lang.HI, "algieba"),
    recorded("तारा", "मऊ, गोड आवाज", Lang.MR, "achernar"),
    recorded("अर्जुन", "शांत, उबदार आवाज", Lang.MR, "algieba"),
    recorded("તારા", "નરમ, મીઠો અવાજ", Lang.GU, "achernar"),
    recorded("અર્જુન", "શાંત, હૂંફાળો અવાજ", Lang.GU, "algieba"),
    recorded("தாரா", "மென்மையான, இனிய குரல்", Lang.TA, "achernar"),
    recorded("அர்ஜுன்", "அமைதியான, கனிவான குரல்", Lang.TA, "algieba"),
    recorded("తార", "మృదువైన, తీయని స్వరం", Lang.TE, "achernar"),
    recorded("అర్జున్", "ప్రశాంతమైన, ఆప్యాయమైన స్వరం", Lang.TE, "algieba"),
    recorded("তারা", "নরম, মিষ্টি কণ্ঠ", Lang.BN, "achernar"),
    recorded("অর্জুন", "শান্ত, উষ্ণ কণ্ঠ", Lang.BN, "algieba"),
    recorded("ತಾರಾ", "ಮೃದುವಾದ, ಸಿಹಿಯಾದ ಧ್ವನಿ", Lang.KN, "achernar"),
    recorded("ಅರ್ಜುನ್", "ಶಾಂತವಾದ, ಆತ್ಮೀಯ ಧ್ವನಿ", Lang.KN, "algieba"),
    recorded("താര", "മൃദുവായ, മധുരമുള്ള ശബ്ദം", Lang.ML, "achernar"),
    recorded("അർജുൻ", "ശാന്തമായ, സ്നേഹമുള്ള ശബ്ദം", Lang.ML, "algieba"),
    recorded("ਤਾਰਾ", "ਨਰਮ, ਮਿੱਠੀ ਆਵਾਜ਼", Lang.PA, "achernar"),
    recorded("ਅਰਜੁਨ", "ਸ਼ਾਂਤ, ਨਿੱਘੀ ਆਵਾਜ਼", Lang.PA, "algieba"),
)

/**
 * The storytellers: offline neural voices run by sherpa-onnx, with no internet.
 * Pages are voiced one sentence at a time. Each sentence is saved once made,
 * and the next one is prepared while the current one plays, so narration flows
 * without gaps after the first sentence.
 */
class NeuralNarrator(private val context: Context) {
    /** The storytellers recorded ahead of time, downloaded per story. */
    val recorded = RecordedStory(context)

    enum class State { IDLE, LOADING, READY, FAILED }

    var state by mutableStateOf(State.IDLE)
        private set
    /** True while the listener is waiting for a sentence that is still being voiced. */
    var buffering by mutableStateOf(false)
        private set

    // The models are heavy and not thread-safe, so all voicing runs on one background thread.
    private val synth = Executors.newSingleThreadExecutor { r ->
        Thread(r, "storyteller").apply { priority = Thread.NORM_PRIORITY - 1 }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + synth)
    private val cacheDir = File(context.cacheDir, "narration")
    private val engines = HashMap<String, OfflineTts>()
    private val broken = HashSet<String>()
    private var track: AudioTrack? = null
    private var trackRate = 0
    private var framesWritten = 0
    private var prefetch: Job? = null

    init {
        // Meera and Raghav's 90 MB voice (the retired "hindivoice" Play asset pack) is no longer used.
        scope.launch { File(context.filesDir, "assetpacks").deleteRecursively() }
    }

    /** Starts loading [voice] in the background so it is ready by the time play is pressed. */
    fun warmUp(voice: StoryVoice) {
        if (voice.engine != "kokoro") return
        scope.launch { engineFor(voice.engine) }
    }

    /** The model behind a voice, loaded on first use. Runs on the voicing thread. */
    private fun engineFor(id: String): OfflineTts? {
        engines[id]?.let { return it }
        if (id in broken) return null
        if (id != "kokoro") return null
        return try {
            state = State.LOADING
            val started = System.currentTimeMillis()
            // Each model holds a lot of memory, so only one is kept loaded at a time.
            engines.values.forEach { runCatching { it.release() } }
            engines.clear()
            val dataDir = espeakData()
            val model = OfflineTtsModelConfig().apply {
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                provider = "cpu"
                debug = false
            }
            model.kokoro = OfflineTtsKokoroModelConfig().apply {
                this.model = "kokoro/model.int8.onnx"
                voices = "kokoro/voices.bin"
                tokens = "kokoro/tokens.txt"
                this.dataDir = dataDir.absolutePath
            }
            // The model is read straight from the APK.
            val engine = OfflineTts(context.assets, OfflineTtsConfig().apply { this.model = model })
            cacheDir.mkdirs()
            engines[id] = engine
            Log.i(TAG, "voice $id ready in ${System.currentTimeMillis() - started} ms, ${engine.sampleRate()} Hz")
            state = State.READY
            engine
        } catch (e: Throwable) {
            Log.w(TAG, "voice $id failed to load", e)
            broken += id
            state = if (engines.isEmpty()) State.FAILED else State.READY
            null
        }
    }

    /** The pronunciation data both models share. It has to be real files, so it is copied out once. */
    private fun espeakData(): File {
        val dataDir = File(context.filesDir, "kokoro/espeak-ng-data")
        val marker = File(context.filesDir, "kokoro/.copied-v1")
        if (!marker.exists()) {
            dataDir.deleteRecursively()
            copyAssets(context.assets, "kokoro/espeak-ng-data", dataDir)
            marker.writeText("ok")
        }
        return dataDir
    }

    private fun copyAssets(assets: AssetManager, path: String, target: File) {
        val children = assets.list(path).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
        } else {
            target.mkdirs()
            children.forEach { copyAssets(assets, "$path/$it", File(target, it)) }
        }
    }

    private fun cacheFile(spoken: String, voice: StoryVoice, speed: Float): File {
        val digest = MessageDigest.getInstance("SHA-1").digest("${voice.engine}|${voice.sid}|$speed|$spoken".toByteArray())
        return File(cacheDir, digest.joinToString("") { "%02x".format(it) } + ".pcm")
    }

    /** The sentence as 16-bit audio, from the saved copy when there is one. Runs on the voicing thread. */
    private fun pcmFor(spoken: String, voice: StoryVoice, speed: Float): ShortArray {
        val file = cacheFile(spoken, voice, speed)
        if (file.length() > 0) {
            val bytes = file.readBytes()
            val out = ShortArray(bytes.size / 2)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
            file.setLastModified(System.currentTimeMillis())
            return out
        }
        val engine = engineFor(voice.engine) ?: error("voice ${voice.engine} is not available")
        val started = System.currentTimeMillis()
        val samples = engine.generate(spoken, voice.sid, speed).samples
        check(samples.isNotEmpty()) { "the voice produced no audio" }
        val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        Log.i(TAG, "${voice.engine}: ${spoken.split(' ').size} words, ${pcm.size * 1000L / voice.sampleRate} ms of audio, in ${System.currentTimeMillis() - started} ms at speed $speed")
        // Saving is only a speed-up. Android may empty the cache folder at any time when the
        // phone is low on space, so make it again, and keep reading even if saving fails.
        runCatching {
            val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(pcm)
            cacheDir.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeBytes(bytes.array())
            tmp.renameTo(file)
        }.onFailure { Log.w(TAG, "could not save a sentence: ${it.message}") }
        return pcm
    }

    /**
     * Reads [text] aloud and suspends until it is finished. [onSentence] is told
     * which part of the text is being spoken. Returns false if the voice is not
     * available, so the caller can fall back. Cancelling stops the audio at once.
     */
    suspend fun speak(text: String, voice: StoryVoice, speed: Float, onSentence: (start: Int, end: Int) -> Unit): Boolean {
        if (voice.engine != "kokoro") return false
        val parts = Sentences.split(text)
        return try {
            coroutineScope {
                val jobs = parts.map { p -> async(synth, start = CoroutineStart.LAZY) { pcmFor(p.spoken, voice, speed) } }
                try {
                    for (i in parts.indices) {
                        jobs[i].start()
                        jobs.getOrNull(i + 1)?.start()
                        if (!jobs[i].isCompleted) buffering = true
                        val pcm = jobs[i].await()
                        buffering = false
                        onSentence(parts[i].start, parts[i].end)
                        play(trimmed(pcm, voice.sampleRate), voice.sampleRate)
                        // A short breath between sentences. Kokoro puts ~0.3 s of silence around
                        // every sentence, which is trimmed off above so the pause is only this.
                        if (i < parts.size - 1) delay(BREATH_MS)
                    }
                } finally {
                    buffering = false
                    jobs.forEach { it.cancel() }
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "narration failed", e)
            false
        }
    }

    /**
     * [pcm] without the silence the voice adds before and after a sentence, keeping a few
     * milliseconds so the first and last sounds are not clipped.
     */
    private fun trimmed(pcm: ShortArray, rate: Int): ShortArray {
        val quiet = (Short.MAX_VALUE * 0.01f).toInt()
        val first = pcm.indexOfFirst { abs(it.toInt()) > quiet }
        if (first < 0) return pcm
        val last = pcm.indexOfLast { abs(it.toInt()) > quiet }
        val margin = rate * 40 / 1000
        return pcm.copyOfRange((first - margin).coerceAtLeast(0), (last + margin + 1).coerceAtMost(pcm.size))
    }

    /**
     * The child's name (with what follows it, such as "," or "'s") in [voice], at the pace the
     * stories about the child were recorded at, to be put into a recorded page. Null if the voice
     * cannot run here.
     */
    suspend fun voiceName(text: String, voice: StoryVoice): ShortArray? {
        if (voice.engine != "kokoro") return null
        return try {
            withContext(synth) { trimmed(pcmFor(Sentences.spoken(text), voice, voice.pace), voice.sampleRate) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "could not voice the name", e)
            null
        }
    }

    /** Voices the child's name ahead of time for the stories about the child. */
    fun prepareName(name: String, voice: StoryVoice) {
        if (voice.engine != "kokoro" || name.isBlank()) return
        scope.launch {
            for (after in listOf("", ",", ".", "'s")) if (runCatching { pcmFor(Sentences.spoken(name + after), voice, voice.pace) }.isFailure) return@launch
        }
    }

    /**
     * Plays a page already put together ([pcm] at [rate]) at [speed] and suspends until it has
     * been heard. [onMark] is told which of [marks] (sample positions where sentences start) has
     * been reached. Returns false if it could not be played.
     */
    suspend fun playPcm(pcm: ShortArray, rate: Int, speed: Float, marks: IntArray, onMark: (Int) -> Unit): Boolean = try {
        var last = -1
        play(pcm, rate, speed) { heard ->
            val i = marks.indexOfLast { heard >= it }.coerceAtLeast(0)
            if (i != last) { last = i; onMark(i) }
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "could not play a page", e)
        false
    }

    /** Voices these texts ahead of time, quietly, so they start instantly later. */
    fun prepare(texts: List<String>, voice: StoryVoice, speed: Float) {
        prefetch?.cancel()
        if (voice.engine != "kokoro") return
        prefetch = scope.launch {
            for (text in texts) for (s in Sentences.split(text)) {
                ensureActive()
                if (runCatching { pcmFor(s.spoken, voice, speed) }.isFailure) return@launch
                yield() // let a sentence the listener is waiting for jump the queue
            }
            prune()
        }
    }

    /** Plays [pcm] at [speed] until it has been heard; [onHeard] is told how many samples of it have been. */
    private suspend fun play(pcm: ShortArray, rate: Int, speed: Float = 1f, onHeard: ((Int) -> Unit)? = null) = withContext(Dispatchers.IO) {
        if (trackRate != rate) {
            runCatching { track?.release() }
            track = null
            framesWritten = 0
        }
        val t = track ?: newTrack(rate).also { track = it; trackRate = rate }
        var finished = false
        try {
            runCatching { if (t.playbackParams.speed != speed) t.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f) }
            val base = framesWritten
            t.play()
            var offset = 0
            while (offset < pcm.size) {
                ensureActive()
                val n = t.write(pcm, offset, min(2048, pcm.size - offset))
                if (n <= 0) break
                offset += n
                framesWritten += n
                onHeard?.invoke(t.playbackHeadPosition - base)
            }
            // write() returns once the audio is queued; wait until it has actually been heard.
            val deadline = System.currentTimeMillis() + (pcm.size * 1000L / rate / speed).toLong() + 1500
            while (isActive && t.playbackHeadPosition < framesWritten && System.currentTimeMillis() < deadline) {
                onHeard?.invoke(t.playbackHeadPosition - base)
                delay(20)
            }
            ensureActive()
            finished = true
        } finally {
            if (!finished) {
                runCatching { t.pause(); t.flush() }
                framesWritten = 0
            }
        }
    }

    private fun newTrack(rate: Int): AudioTrack {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minSize = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minSize * 2)
            .build()
    }

    /** Keeps saved narration under a fixed size by dropping what was heard longest ago. */
    private fun prune() {
        val files = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= MAX_CACHE_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    fun release() {
        recorded.stop()
        scope.coroutineContext[Job]?.cancel()
        runCatching { track?.release() }
        track = null
        // Engines are freed on their own thread so one is never pulled out from under a sentence in progress.
        synth.executor.execute {
            engines.values.forEach { runCatching { it.release() } }
            engines.clear()
        }
        synth.close()
    }

    private companion object {
        const val TAG = "Storyteller"
        // With the 40 ms kept on each side of a sentence, about a third of a second in all.
        const val BREATH_MS = 250L
        const val MAX_CACHE_BYTES = 200L * 1024 * 1024
    }
}
