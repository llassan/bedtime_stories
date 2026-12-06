package com.vikash.bedtimestories.data

import com.vikash.bedtimestories.audio.RecordedText
import org.junit.Test
import java.io.File

/**
 * Writes every traditional tale, in every language (English for the Kokoro recordings, the
 * rest for Chirp), and the English stories about the child (with `{name}` left in, recorded
 * around the name by render_kokoro.py), as the app says it (sentence by sentence, with each sentence's place in the page), to
 * app/build/narration/stories.json for tools/narration/render.mjs
 * and render_kokoro.py. Not a check; it always passes.
 */
class NarrationExport {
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
        val langs = Lang.entries
        val out = StringBuilder("[\n")
        var first = true
        for (story in ClassicTales.stories + StoryLibrary.stories) for (lang in langs) {
            if (!story.has(lang)) continue
            val texts = story.pages(lang).map { it.text(lang) }
            val pages = RecordedText.sentences(texts)
            if (!first) out.append(",\n"); first = false
            out.append("""{"story":${q(story.id)},"lang":${q(lang.name.lowercase())},"key":${q(RecordedText.key(texts))},"pages":[""")
            out.append(pages.withIndex().joinToString(",") { (i, page) ->
                val text = texts[i]
                "[" + page.joinToString(",") { """{"start":${it.start},"end":${it.end},"spoken":${q(it.spoken)},"text":${q(text.substring(it.start, it.end))}}""" } + "]"
            })
            out.append("]}")
        }
        out.append("\n]\n")
        File("build/narration").mkdirs()
        File("build/narration/stories.json").writeText(out.toString())
    }
}
