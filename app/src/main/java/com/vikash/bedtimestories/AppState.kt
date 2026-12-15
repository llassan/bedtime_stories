package com.vikash.bedtimestories

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vikash.bedtimestories.audio.RECORDED_VOICE
import com.vikash.bedtimestories.audio.RETIRED_VOICE
import com.vikash.bedtimestories.audio.STORY_VOICES
import com.vikash.bedtimestories.audio.StoryVoice
import com.vikash.bedtimestories.data.ClassicTales
import com.vikash.bedtimestories.data.Lang
import com.vikash.bedtimestories.data.Story
import com.vikash.bedtimestories.data.UI_TEXT
import com.vikash.bedtimestories.data.StoryLibrary
import com.vikash.bedtimestories.data.StoryMaker
import com.vikash.bedtimestories.ui.art.ChildLook

sealed interface Screen {
    data object Home : Screen
    data class Reader(val storyId: String) : Screen
    data object Maker : Screen
    data object Profile : Screen
}

enum class SleepMode(val label: String, val labelHi: String, val minutes: Int) {
    OFF("Off", "बंद", 0),
    M5("5 minutes", "5 मिनट", 5),
    M15("15 minutes", "15 मिनट", 15),
    M30("30 minutes", "30 मिनट", 30),
    END("When this story ends", "कहानी ख़त्म होने पर", -1),
}

/** Everything the screens share: the child's profile, saved choices, and what is on screen. */
class AppState(context: Context) {
    private val prefs = context.getSharedPreferences("bedtime", Context.MODE_PRIVATE)

    var childName by mutableStateOf(prefs.getString("name", "") ?: "")
        private set
    var look by mutableStateOf(
        prefs.getInt("hair", 2).let { hair ->
            ChildLook(
                prefs.getInt("skin", 1), hair, prefs.getInt("hairColor", 0), prefs.getInt("pajama", 0),
                // Profiles saved before the boy/girl choice existed keep the look their hairstyle suggests.
                girl = prefs.getBoolean("girl", ChildLook.looksLikeGirl(hair)),
            )
        }
    )
        private set
    /** Which storyteller reads: an index into [STORY_VOICES]. */
    var lang by mutableStateOf(runCatching { Lang.valueOf(prefs.getString("lang", "EN") ?: "EN") }.getOrDefault(Lang.EN))
        private set
    var voice by mutableStateOf(savedVoice(lang))
        private set
    var onboarded by mutableStateOf(prefs.getBoolean("onboarded", false))
        private set
    var favorites by mutableStateOf(prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet())
        private set
    var customIds by mutableStateOf(
        (prefs.getString("custom", "") ?: "").split(';').filter { StoryMaker.fromId(it) != null }
    )
        private set
    var musicOn by mutableStateOf(prefs.getBoolean("music", true))
        private set
    var slowVoice by mutableStateOf(prefs.getBoolean("slowVoice", false))
        private set

    var screen by mutableStateOf<Screen>(Screen.Home)
        private set
    private var playingState by mutableStateOf(false)
    /** True while a story is being read aloud. Changes are passed to [onPlayingChange] at once, even off screen. */
    var playing: Boolean
        get() = playingState
        set(value) {
            if (value == playingState) return
            playingState = value
            listeningTo = if (value) (screen as? Screen.Reader)?.storyId ?: listeningTo else null
            onPlayingChange?.invoke(value)
        }
    var onPlayingChange: ((Boolean) -> Unit)? = null
    /** The story being read aloud. It keeps playing when the listener goes back to the list. */
    var listeningTo by mutableStateOf<String?>(null)
        private set
    /** Whether the screen stays on while a story plays. Off, the phone may lock and the story plays on. */
    var screenOn by mutableStateOf(prefs.getBoolean("screenOn", true))
        private set
    var foreground by mutableStateOf(true)
    var goodnight by mutableStateOf(false)
    var sleepMode by mutableStateOf(SleepMode.OFF)
        private set
    /** elapsedRealtime at which the sleep timer fires; 0 when no timed sleep is set. */
    var sleepDeadline by mutableLongStateOf(0L)
        private set

    /** Going back to the list keeps the story playing; opening anything else stops it. */
    fun go(to: Screen) {
        val playsOn = to == Screen.Home || (to is Screen.Reader && to.storyId == listeningTo)
        if (!playsOn) playing = false
        screen = to
    }

    fun keepScreenOn(on: Boolean) {
        screenOn = on
        prefs.edit().putBoolean("screenOn", on).apply()
    }

    /** The page a story was left on (in this language), so it opens there next time. */
    fun savedPage(id: String, pageCount: Int): Int =
        prefs.getInt("page_${lang.name}_$id", 0).takeIf { it in 0 until pageCount } ?: 0

    /** Remembers [page] of story [id]; reaching the end (or the first page) forgets it. */
    fun savePage(id: String, page: Int, pageCount: Int) {
        val key = "page_${lang.name}_$id"
        if (page in 1 until pageCount) prefs.edit().putInt(key, page).apply() else prefs.edit().remove(key).apply()
    }

    val storyVoice: StoryVoice get() = STORY_VOICES[voice]
    /** Each voice has its own calm pace; "extra slow" stretches it a little further. */
    val speed: Float get() = storyVoice.pace * (if (slowVoice) 0.84f else 1f)

    /** The voice last chosen for a language, or the first one that speaks it. */
    private fun savedVoice(l: Lang): Int {
        val saved = prefs.getInt("voice_" + l.name, -1)
        if (saved in STORY_VOICES.indices && STORY_VOICES[saved].lang == l) {
            val v = STORY_VOICES[saved]
            if (v.engine != RETIRED_VOICE) return saved
            // A retired storyteller: move the choice to the voice that took over.
            val next = STORY_VOICES.indexOfFirst { it.lang == l && it.engine != RETIRED_VOICE && it.recording == v.recording }
            if (next >= 0) { prefs.edit().putInt("voice_" + l.name, next).apply(); return next }
        }
        // Until a family picks one, a recorded storyteller reads where the language has one.
        return STORY_VOICES.indexOfFirst { it.lang == l && it.engine == RECORDED_VOICE }.takeIf { it >= 0 }
            ?: STORY_VOICES.indexOfFirst { it.lang == l }
    }

    fun chooseLang(l: Lang) {
        playing = false
        lang = l
        voice = savedVoice(l)
        prefs.edit().putString("lang", l.name).apply()
    }

    /** Picks the English or the Hindi wording for the app's own labels. */
    fun t(en: String, hi: String): String = when (lang) {
        Lang.EN -> en
        Lang.HI -> hi
        else -> {
            // Marathi and Gujarati wording lives in Strings.kt, keyed by the English text,
            // with the child's and the storyteller's names swapped out for placeholders.
            var key = en
            if (childName.isNotEmpty()) key = key.replace(childName, "{n}")
            key = key.replace(storyVoice.name, "{v}")
            UI_TEXT[lang]?.get(key)?.replace("{n}", childName)?.replace("{v}", storyVoice.name) ?: en
        }
    }

    fun saveProfile(name: String, look: ChildLook) {
        childName = name.trim()
        this.look = look
        onboarded = true
        prefs.edit().putString("name", childName)
            .putInt("skin", look.skin).putInt("hair", look.hair)
            .putInt("hairColor", look.hairColor).putInt("pajama", look.pajama).putBoolean("girl", look.girl)
            .putBoolean("onboarded", true).apply()
    }

    fun chooseVoice(index: Int) {
        voice = index
        prefs.edit().putInt("voice_" + lang.name, index).apply()
    }

    fun setSlow(slow: Boolean) {
        slowVoice = slow
        prefs.edit().putBoolean("slowVoice", slow).apply()
    }

    fun toggleFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    fun toggleMusic() {
        musicOn = !musicOn
        prefs.edit().putBoolean("music", musicOn).apply()
    }

    fun addCustom(id: String) {
        if (id !in customIds) {
            customIds = listOf(id) + customIds
            prefs.edit().putString("custom", customIds.joinToString(";")).apply()
        }
    }

    fun removeCustom(id: String) {
        customIds = customIds - id
        if (id in favorites) toggleFavorite(id)
        prefs.edit().putString("custom", customIds.joinToString(";")).apply()
    }

    fun setSleep(mode: SleepMode) {
        sleepMode = mode
        sleepDeadline = if (mode.minutes > 0) SystemClock.elapsedRealtime() + mode.minutes * 60_000L else 0L
    }

    fun triggerGoodnight() {
        playing = false
        sleepMode = SleepMode.OFF
        sleepDeadline = 0L
        goodnight = true
    }

    fun allStories(): List<Story> = (customIds.mapNotNull { StoryMaker.fromId(it) } + StoryLibrary.stories + ClassicTales.stories).filter { it.has(lang) }

    fun story(id: String): Story? = (StoryLibrary.stories + ClassicTales.stories).firstOrNull { it.id == id } ?: StoryMaker.fromId(id)

    fun title(story: Story) = fill(story.title(lang))
    fun text(page: com.vikash.bedtimestories.data.Page) = fill(page.text(lang))

    /** Puts the child's name into story text. */
    fun fill(text: String): String = text.replace("{name}", childName)
}
