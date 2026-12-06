package com.vikash.bedtimestories.audio

import java.security.MessageDigest

/**
 * What a recorded story says, and the name of that recording. Recordings are made ahead of
 * time from exactly this text (tools/narration), so the key changes whenever the text does,
 * and the app never plays audio that no longer matches the page.
 */
object RecordedText {
    /**
     * The sentences of each page, as the voice says them. Pages of the stories about the child
     * keep `{name}` where the name goes: it splits as a word that starts a sentence, and the
     * sentence keeps the placeholder, so the recording is the same whatever the child is called.
     */
    fun sentences(pages: List<String>): List<List<Sentence>> = pages.map(::sentencesOf)

    private fun sentencesOf(page: String): List<Sentence> {
        if (NAME !in page) return Sentences.split(page)
        // Same length as the placeholder, so every position stays where it is in [page].
        return Sentences.split(page.replace(NAME, "Nnnnnn")).map {
            Sentence(it.start, it.end, Sentences.spoken(page.substring(it.start, it.end)))
        }
    }

    const val NAME = "{name}"

    /** A short fingerprint of the spoken text, used in the recording's address. */
    fun key(pages: List<String>): String {
        val spoken = sentences(pages).joinToString("\n\n") { page -> page.joinToString("\n") { it.spoken } }
        val digest = MessageDigest.getInstance("SHA-1").digest(spoken.toByteArray())
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}
