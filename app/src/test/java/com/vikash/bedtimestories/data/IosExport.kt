package com.vikash.bedtimestories.data

import com.vikash.bedtimestories.audio.RecordedText
import org.junit.Test
import java.io.File

/**
 * Writes the built-in stories (every language), with the recording key and sentence ranges of
 * each, and the app's own wording in the languages beyond English and Hindi, to
 * app/build/ios/ for the iOS app (~/ios_apps/BedtimeStories, tools/import-stories.sh).
 * Not a check; it always passes.
 */
class IosExport {
    private fun q(s: String) = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    @Test
    fun export() {
        val out = StringBuilder("[\n")
        var first = true
        for (story in StoryLibrary.stories + ClassicTales.stories) {
            if (!first) out.append(",\n"); first = false
            out.append("""{"id":${q(story.id)},"mood":${q(story.mood.name)},"scene":${q(story.scene.name)},"cover":${q(story.cover)},"classic":${story.classic},"langs":{""")
            out.append(Lang.entries.filter { story.has(it) }.joinToString(",") { lang ->
                val pages = story.pages(lang)
                val texts = pages.map { it.text(lang) }
                val sentences = RecordedText.sentences(texts)
                val pageJson = pages.indices.joinToString(",") { i ->
                    """{"text":${q(texts[i])},"art":${q(pages[i].art)},"s":[${sentences[i].joinToString(",") { "[${it.start},${it.end}]" }}]}"""
                }
                """${q(lang.name)}:{"title":${q(story.title(lang))},"moral":${q(story.moral(lang))},"voiceKey":${q(story.voiceKey(lang))},"minutes":${story.minutes(lang)},"key":${q(RecordedText.key(texts))},"pages":[$pageJson]}"""
            })
            out.append("}}")
        }
        out.append("\n]\n")
        File("build/ios").mkdirs()
        File("build/ios/stories.json").writeText(out.toString())

        val ui = UI_TEXT.entries.joinToString(",\n") { (lang, map) ->
            "${q(lang.name)}:{" + map.entries.joinToString(",") { (k, v) -> "${q(k)}:${q(v)}" } + "}"
        }
        File("build/ios/ui.json").writeText("{\n$ui\n}\n")
    }
}
