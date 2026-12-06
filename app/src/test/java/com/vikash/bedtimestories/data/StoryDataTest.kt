package com.vikash.bedtimestories.data

import com.vikash.bedtimestories.audio.RECORDED_VOICE
import com.vikash.bedtimestories.audio.RETIRED_VOICE
import com.vikash.bedtimestories.audio.RecordedText
import com.vikash.bedtimestories.audio.STORY_VOICES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the story data: lengths, languages and the short versions the other languages keep. */
class StoryDataTest {
    private val others = Lang.entries - Lang.EN - Lang.HI

    @Test
    fun originalsAreLongAndEnglish() {
        for (s in StoryLibrary.stories) {
            assertTrue("${s.id} is not long", s.long)
            assertTrue("${s.id} reads ${s.minutes(Lang.EN)} min", s.minutes(Lang.EN) in 5..8)
            assertTrue("${s.id} child named", s.pages.count { "{name}" in it.text } >= 3)
        }
    }

    @Test
    fun talesAreLongInEnglishAndHindiAndShortElsewhere() {
        assertEquals(40, ClassicTales.stories.size)
        for (s in ClassicTales.stories) {
            assertTrue("${s.id} is not long", s.long)
            assertTrue("${s.id} reads ${s.minutes(Lang.EN)} min", s.minutes(Lang.EN) in 5..8)
            assertTrue("${s.id} missing Hindi", s.pages.all { it.hi != null } && s.has(Lang.HI))
            for (lang in others) {
                assertTrue("${s.id} lost $lang", s.has(lang))
                val short = s.pages(lang)
                assertTrue("${s.id} $lang should be the short version", short.size in 4..6)
                assertTrue("${s.id} $lang text is not $lang", short.all { it.text(lang) != it.text })
                assertTrue("${s.id} $lang recordings must stay with the short version", s.voiceKey(lang) == s.id)
            }
            assertEquals("${s.id}+long", s.voiceKey(Lang.EN))
        }
    }

    @Test
    fun englishStorytellersAreTheRecordedThree() {
        val english = STORY_VOICES.filter { it.lang == Lang.EN && it.engine != RETIRED_VOICE }
        assertEquals(listOf("bella", "emma", "george"), english.map { it.recording })
    }

    @Test
    fun everyIndianLanguageHasBothRecordedStorytellers() {
        for (lang in Lang.entries - Lang.EN) {
            val recorded = STORY_VOICES.filter { it.lang == lang && it.engine == RECORDED_VOICE }.map { it.recording }
            assertEquals("$lang", listOf("achernar", "algieba"), recorded)
        }
        // A retired storyteller hands its listeners to a voice in the same language.
        for (v in STORY_VOICES.filter { it.engine == RETIRED_VOICE }) {
            assertTrue("${v.name} has no successor", STORY_VOICES.any { it.lang == v.lang && it.engine != RETIRED_VOICE && it.recording == v.recording })
        }
        // A recording's address must not change unless the words do.
        val texts = ClassicTales.stories.first().pages(Lang.HI).map { it.text(Lang.HI) }
        assertEquals(RecordedText.key(texts), RecordedText.key(texts.toList()))
        assertTrue(RecordedText.key(texts) != RecordedText.key(texts.dropLast(1)))
    }

    @Test
    fun theNameStartsASentenceAndStaysInIt() {
        val page = "At the pond, a frog held the button. {name} smiled gently. “Thank you, {name},” said the Moon."
        val parts = RecordedText.sentences(listOf(page)).single()
        assertEquals(listOf("At the pond, a frog held the button.", "{name} smiled gently.", "Thank you, {name}, said the Moon."), parts.map { it.spoken })
        assertEquals("{name} smiled gently.", page.substring(parts[1].start, parts[1].end))
    }

    @Test
    fun everyNameInTheStoriesAboutTheChildIsInASentence() {
        for (story in StoryLibrary.stories) for (page in story.pages(Lang.EN)) {
            val text = page.text(Lang.EN)
            val said = RecordedText.sentences(listOf(text)).single().sumOf { it.spoken.split("{name}").size - 1 }
            assertEquals("${story.id}: $text", text.split("{name}").size - 1, said)
        }
    }
}
