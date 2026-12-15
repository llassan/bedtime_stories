package com.vikash.bedtimestories.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vikash.bedtimestories.AppState
import com.vikash.bedtimestories.SleepMode
import com.vikash.bedtimestories.data.ClassicTales
import com.vikash.bedtimestories.data.Lang
import com.vikash.bedtimestories.data.Story
import com.vikash.bedtimestories.data.StoryLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads a story aloud page after page. It runs outside the screen's composition,
 * so it keeps going when the phone is locked or the app is in the background,
 * where Compose stops recomposing. The reader screen follows [page] when it is
 * visible, and [turn] tells it the page was turned by the player rather than by
 * the listener.
 */
class ReadAloud(
    private val app: AppState,
    private val neural: NeuralNarrator,
    private val narrator: Narrator,
    private val voice: VoiceBox,
) {
    private val recorded get() = neural.recorded
    /** True while a recorded story is being downloaded before it plays. */
    val preparing: Boolean get() = neural.recorded.downloading

    var storyId by mutableStateOf<String?>(null)
        private set
    var page by mutableIntStateOf(0)
        private set
    /** Goes up each time the player itself moves to another page. */
    var turn by mutableIntStateOf(0)
        private set
    /** The part of the current page that is being spoken. */
    var highlight by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    /** True when a recorded storyteller was chosen but its recording could not be fetched, so another voice reads. */
    var standingIn by mutableStateOf(false)
        private set
    /** True when no voice could read the page, so the screen can say why it stopped. */
    var failed by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    /**
     * Whether [teller] has a recording of [story] to download (or already downloaded). The English
     * storytellers recorded the traditional tales and the stories about the child (around the
     * child's name, which the phone voices and puts in), not the ones made in the story maker.
     */
    fun hasRecording(teller: StoryVoice, story: Story) =
        teller.engine == RECORDED_VOICE || (teller.recording != null && teller.engine == "kokoro" && !story.custom &&
            (ClassicTales.stories.any { it.id == story.id } || StoryLibrary.stories.any { it.id == story.id }))

    /** Starts reading [story] at page [from], with the parent's recordings when [myVoice] is on. */
    fun start(story: Story, from: Int, myVoice: Boolean) {
        job?.cancel()
        storyId = story.id
        page = from
        failed = false
        highlight = null
        val pages = story.pages(app.lang)
        val voiceKey = story.voiceKey(app.lang)
        val lang = app.lang
        val teller = app.storyVoice
        job = scope.launch {
            // A recorded storyteller: fetch the whole story first (once), so it keeps playing
            // with the phone locked and offline. Without it the offline voices read instead.
            // Recordings are of the text with `{name}` left in, so they are the same for every child.
            val templates = pages.map { it.text(lang) }
            val recording = if (hasRecording(teller, story) && !(myVoice && voice.count(voiceKey) > 0)) {
                recorded.get(teller.recording!!, lang, story.id, templates, from)
            } else null
            val sentences = if (recording != null) RecordedText.sentences(templates) else emptyList()
            // Where a sentence of the recording sits on the page the child sees.
            fun mark(p: Int, i: Int) {
                sentences[p].getOrNull(i)?.let { highlight = filled(templates[p], it.start) to filled(templates[p], it.end) }
            }
            standingIn = teller.engine == RECORDED_VOICE && recording == null && !(myVoice && voice.count(voiceKey) > 0)
            var p = from
            while (isActive) {
                if (p != page) {
                    page = p
                    turn++
                }
                app.savePage(story.id, p, pages.size)
                if (p >= pages.size) {
                    // "The End": stop, and go to sleep if the timer was waiting for the story to finish.
                    if (app.sleepMode == SleepMode.END) app.triggerGoodnight() else app.playing = false
                    break
                }
                delay(350)
                val text = app.text(pages[p])
                val own = voice.file(voiceKey, p)
                val ok = if (myVoice && own.length() > 0) {
                    voice.play(own)
                } else if (recording != null && recording.pages[p].seq != null && spliced(recording.pages[p], teller) { i -> mark(p, i) }) {
                    true
                } else if (recording != null && recording.pages[p].seq == null && recorded.play(recording.pages[p], if (app.slowVoice) 0.88f else 1f) { i -> mark(p, i) }) {
                    true
                } else {
                    // No recording (or this page could not be fetched): the offline voices read it.
                    // The storyteller first; the phone's own voice only if that cannot run here.
                    neural.speak(text, teller, app.speed) { s, e -> highlight = s to e } ||
                        narrator.speak(text, app.slowVoice, app.lang.locale) { s, e -> highlight = s to e }
                }
                highlight = null
                if (!ok) {
                    failed = true
                    app.playing = false
                    break
                }
                delay(1000)
                p++
            }
        }
    }

    /**
     * Plays a page recorded around the child's name: the name is voiced on the phone by the same
     * storyteller and put into the recording. False if that cannot be done, so another voice reads.
     */
    private suspend fun spliced(page: RecordedPage, teller: StoryVoice, onSentence: (Int) -> Unit): Boolean {
        if (!recorded.await(page)) return false
        val name = app.childName.trim()
        val names = HashMap<String, ShortArray>()
        for (bit in page.seq.orEmpty()) if (bit is Bit.Name && bit.after !in names) {
            names[bit.after] = if (name.isEmpty()) ShortArray(0) else neural.voiceName(name + bit.after, teller) ?: return false
        }
        val (pcm, marks) = withContext(Dispatchers.Default) { recorded.splice(page, names, teller.sampleRate) } ?: return false
        return neural.playPcm(pcm, teller.sampleRate, if (app.slowVoice) 0.88f else 1f, marks, onSentence)
    }

    /** Where position [at] of [template] lands once `{name}` is replaced by the child's name. */
    private fun filled(template: String, at: Int): Int {
        val grow = app.childName.length - RecordedText.NAME.length
        var shift = 0
        var i = template.indexOf(RecordedText.NAME)
        while (i in 0 until at) {
            shift += grow
            i = template.indexOf(RecordedText.NAME, i + RecordedText.NAME.length)
        }
        return at + shift
    }

    /** Stops at once, mid-sentence. */
    fun stop() {
        standingIn = false
        job?.cancel()
        job = null
        highlight = null
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
