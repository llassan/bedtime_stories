package com.vikash.bedtimestories.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vikash.bedtimestories.data.Lang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * One recorded page: its audio file, where each sentence starts and ends (milliseconds), and
 * whether the file has arrived yet (pages download while earlier ones play).
 */
class RecordedPage(val file: File, val sentences: List<LongRange>, val ready: CompletableDeferred<Boolean>)

/** A story recorded by one voice in one language. */
class Recording(val pages: List<RecordedPage>)

/**
 * The storytellers whose stories were recorded ahead of time by real voices (Google Chirp 3 HD,
 * see tools/narration). The first time a story is played, its pages are downloaded from
 * llassan.com, starting with the page being read, and kept on the phone, so the story plays again
 * without the internet. Nothing about the child is sent: the address names only the voice, the
 * language, the story and a fingerprint of its text.
 *
 * When a recording cannot be fetched (no internet, or the text changed in a newer app), the
 * caller falls back to the offline voices.
 */
class RecordedStory(context: Context) {
    /** True while the page about to be read is still downloading. */
    var downloading by mutableStateOf(false)
        private set

    private val root = File(context.filesDir, "recorded")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var player: MediaPlayer? = null

    private fun dir(voice: String, lang: Lang, storyId: String, key: String) =
        File(root, "$voice/${lang.name.lowercase()}/$storyId/$key")

    private fun url(voice: String, lang: Lang, path: String) = "$BASE/$voice/${lang.name.lowercase()}/$path"

    /**
     * The recording of [storyId] in [lang] by [voice] whose text is [pageTexts]. If it is not on
     * the phone yet, its pages start downloading in the background, page [from] first. Null when
     * it cannot be had right now.
     */
    suspend fun get(voice: String, lang: Lang, storyId: String, pageTexts: List<String>, from: Int): Recording? = withContext(Dispatchers.IO) {
        val key = RecordedText.key(pageTexts)
        val dir = dir(voice, lang, storyId, key)
        val done = File(dir, "index.json")
        if (done.isFile) {
            read(done, dir, pageTexts.size)?.let { dir.setLastModified(System.currentTimeMillis()); return@withContext it }
        }
        downloading = true
        try {
            dir.mkdirs()
            val index = File(dir, "index.part")
            if (index.length() == 0L) fetch(url(voice, lang, "$storyId/$key/index.json"), index) ?: return@withContext null
            val rec = read(index, dir, pageTexts.size) ?: return@withContext null
            scope.launch {
                // The page being read first, then the rest in order.
                val order = (from until rec.pages.size) + (0 until from)
                for (i in order) {
                    val page = rec.pages[i]
                    if (page.ready.isCompleted) continue
                    val tmp = File(page.file.path + ".tmp")
                    val ok = runCatching { fetch(url(voice, lang, "$storyId/$key/${page.file.name}"), tmp) != null }.getOrDefault(false) && tmp.renameTo(page.file)
                    page.ready.complete(ok)
                    if (!ok) { rec.pages.forEach { it.ready.complete(it.file.length() > 0) }; return@launch }
                }
                index.renameTo(done)
                prune()
            }
            rec
        } catch (e: Exception) {
            Log.w(TAG, "could not get $voice/$lang/$storyId: ${e.message}")
            null
        } finally {
            downloading = false
        }
    }

    /** The pages listed in [index], each marked ready when its file is already on the phone. */
    private fun read(index: File, dir: File, pageCount: Int): Recording? = runCatching {
        val json = JSONObject(index.readText()).getJSONArray("pages")
        if (json.length() != pageCount) return null
        Recording((0 until json.length()).map { i ->
            val p = json.getJSONObject(i)
            val file = File(dir, p.getString("file"))
            val s = p.getJSONArray("sentences")
            val ready = CompletableDeferred<Boolean>().apply { if (file.length() > 0) complete(true) }
            RecordedPage(file, (0 until s.length()).map { j -> s.getJSONArray(j).let { it.getLong(0)..it.getLong(1) } }, ready)
        })
    }.getOrNull()

    private fun fetch(address: String, target: File): File? {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        try {
            if (c.responseCode != 200) { c.disconnect(); return null }
            // The site answers unknown paths with its home page; a recording is never HTML.
            if (c.contentType?.startsWith("text/html") == true) { c.disconnect(); return null }
            // Reading the body to the end (and not disconnecting) lets the next page reuse the connection.
            c.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
            return target.takeIf { it.length() > 0 }
        } catch (e: Exception) {
            c.disconnect()
            throw e
        }
    }

    /**
     * Keeps downloaded stories under a fixed size by dropping the ones played longest ago. Stories
     * the family saved for offline listening (a ".keep" mark on that voice and language) stay.
     */
    private fun prune() {
        val stories = root.walkTopDown().filter { File(it, "index.json").isFile }
            .filter { !File(it.parentFile?.parentFile, KEEP).exists() }
            .sortedBy { it.lastModified() }.toList()
        var total = stories.sumOf { d -> d.listFiles()?.sumOf { it.length() } ?: 0 }
        for (d in stories) {
            if (total <= MAX_BYTES) break
            total -= d.listFiles()?.sumOf { it.length() } ?: 0
            d.deleteRecursively()
        }
    }

    /**
     * Plays one page and suspends until it ends. [onSentence] is told which sentence is being
     * heard. Returns false if the page could not be played. Cancelling stops it at once.
     */
    suspend fun play(page: RecordedPage, speed: Float, onSentence: (Int) -> Unit): Boolean {
        val waiting = !page.ready.isCompleted
        if (waiting) downloading = true
        try { if (!page.ready.await()) return false } finally { if (waiting) downloading = false }
        val mp = MediaPlayer()
        player = mp
        return try {
            val ended = CompletableDeferred<Boolean>()
            withContext(Dispatchers.IO) {
                mp.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                mp.setDataSource(page.file.path)
                mp.prepare()
            }
            mp.setOnCompletionListener { ended.complete(true) }
            mp.setOnErrorListener { _, what, extra -> Log.w(TAG, "playback error $what/$extra"); ended.complete(false); true }
            if (speed != 1f) mp.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
            mp.start()
            var last = -1
            while (!ended.isCompleted && currentCoroutineContext().isActive) {
                val at = mp.currentPosition.toLong()
                val i = page.sentences.indexOfLast { at >= it.first }.coerceAtLeast(0)
                if (i != last) { last = i; onSentence(i) }
                delay(60)
            }
            ended.await()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "could not play ${page.file}", e)
            false
        } finally {
            runCatching { mp.stop() }
            mp.release()
            if (player === mp) player = null
        }
    }

    /** Plays a voice's short greeting for the storyteller list. Downloads it the first time. */
    suspend fun hello(voice: String, lang: Lang): Boolean {
        val file = File(root, "$voice/${lang.name.lowercase()}/hello.mp3")
        val ok = file.length() > 0 || withContext(Dispatchers.IO) {
            runCatching { file.parentFile?.mkdirs(); fetch(url(voice, lang, "hello.mp3"), file) != null }.getOrDefault(false)
        }
        return ok && play(RecordedPage(file, listOf(0L..0L), CompletableDeferred(true)), 1f) {}
    }

    /** Which voice and language ("achernar/HI") is being saved for offline listening, if any. */
    var saving by mutableStateOf<String?>(null)
        private set
    var saved by mutableIntStateOf(0)
        private set
    var saveFailed by mutableStateOf<String?>(null)
        private set

    /** How many of [stories] (id to page texts) are fully on the phone for [voice] in [lang]. */
    fun savedCount(voice: String, lang: Lang, stories: List<Pair<String, List<String>>>): Int =
        stories.count { (id, texts) -> File(dir(voice, lang, id, RecordedText.key(texts)), "index.json").isFile }

    /** Megabytes the saved stories of [voice] in [lang] take on the phone. */
    fun savedMb(voice: String, lang: Lang): Int =
        (File(root, "$voice/${lang.name.lowercase()}").walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_000_000).toInt()

    /** Downloads every one of [stories] for [voice] in [lang], so all of them play without the internet. */
    fun saveAll(voice: String, lang: Lang, stories: List<Pair<String, List<String>>>) {
        if (saving != null) return
        val key = "$voice/${lang.name}"
        saving = key
        saveFailed = null
        scope.launch {
            File(root, "$voice/${lang.name.lowercase()}").apply { mkdirs(); File(this, KEEP).writeText("saved for offline") }
            saved = savedCount(voice, lang, stories)
            for ((id, texts) in stories) {
                if (File(dir(voice, lang, id, RecordedText.key(texts)), "index.json").isFile) continue
                val rec = get(voice, lang, id, texts, 0)
                val ok = rec != null && rec.pages.all { it.ready.await() }
                if (!ok) { saveFailed = key; break }
                // The background download marks the story complete just after its last page.
                for (wait in 0 until 50) { if (File(dir(voice, lang, id, RecordedText.key(texts)), "index.json").isFile) break; delay(100) }
                saved = savedCount(voice, lang, stories)
            }
            saving = null
        }
    }

    /** Deletes the stories saved for [voice] in [lang]. They download again when next played. */
    fun removeSaved(voice: String, lang: Lang) {
        if (saving != null) return
        File(root, "$voice/${lang.name.lowercase()}").deleteRecursively()
        saved = 0
    }

    fun stop() {
        runCatching { player?.stop() }
    }

    private companion object {
        const val TAG = "RecordedStory"
        const val BASE = "https://llassan.com/bedtime-stories/audio"
        const val MAX_BYTES = 250L * 1024 * 1024
        const val KEEP = ".keep"
    }
}
