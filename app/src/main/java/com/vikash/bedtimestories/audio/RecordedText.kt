package com.vikash.bedtimestories.audio

import java.security.MessageDigest

/**
 * What a recorded story says, and the name of that recording. Recordings are made ahead of
 * time from exactly this text (tools/narration), so the key changes whenever the text does,
 * and the app never plays audio that no longer matches the page.
 */
object RecordedText {
    /** The sentences of each page, as the voice says them. */
    fun sentences(pages: List<String>): List<List<Sentence>> = pages.map { Sentences.split(it) }

    /** A short fingerprint of the spoken text, used in the recording's address. */
    fun key(pages: List<String>): String {
        val spoken = sentences(pages).joinToString("\n\n") { page -> page.joinToString("\n") { it.spoken } }
        val digest = MessageDigest.getInstance("SHA-1").digest(spoken.toByteArray())
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}
