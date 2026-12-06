package com.vikash.bedtimestories.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.vikash.bedtimestories.AppState
import com.vikash.bedtimestories.audio.Narrator
import com.vikash.bedtimestories.audio.NeuralNarrator
import com.vikash.bedtimestories.audio.RECORDED_VOICE
import com.vikash.bedtimestories.audio.RecordedStory
import com.vikash.bedtimestories.data.ClassicTales
import com.vikash.bedtimestories.data.StoryLibrary
import com.vikash.bedtimestories.audio.RETIRED_VOICE
import com.vikash.bedtimestories.audio.SYSTEM_VOICE
import com.vikash.bedtimestories.audio.STORY_VOICES
import com.vikash.bedtimestories.data.Lang
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Lets the family choose a storyteller and hear each one say hello. */
@Composable
fun VoicePicker(app: AppState, neural: NeuralNarrator, narrator: Narrator, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var previewing by remember { mutableIntStateOf(-1) }
    var job by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (STORY_VOICES.any { it.lang == app.lang && it.engine == RECORDED_VOICE }) {
            Text(
                app.t(
                    "Tara and Arjun are real voices that read the traditional tales. Each story downloads the first time it plays (about 1 to 3 MB), then works without internet.",
                    "तारा और अर्जुन असली आवाज़ें हैं जो पंचतंत्र और नीति कथाएँ सुनाती हैं। हर कहानी पहली बार चलने पर डाउनलोड होती है (लगभग 1 से 3 MB), फिर बिना इंटरनेट के चलती है।",
                ),
                color = Mist,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (app.lang == Lang.EN && app.storyVoice.recording != null) {
            // English: every built-in story is recorded with these storytellers; in the stories
            // about the child, the phone voices only the name and puts it into the recording.
            Text(
                "Every story is recorded ahead of time, so it plays smoothly on any phone; in the stories about your child, the phone says the name. Each story downloads the first time it plays (about 2 MB), then works without internet.",
                color = Mist,
                style = MaterialTheme.typography.bodySmall,
            )
            SaveForOffline(app, neural.recorded, app.storyVoice.recording!!)
        }
        if (app.storyVoice.engine == RECORDED_VOICE) {
            SaveForOffline(app, neural.recorded, app.storyVoice.recording!!)
        } else if (app.storyVoice.engine == SYSTEM_VOICE) {
            // Recorded storytellers have nothing to wake up; the note above covers them.
        } else if (app.storyVoice.engine == SYSTEM_VOICE) {
            Text(app.t("This language is read by your phone’s own voice. If you hear nothing, install it in the phone’s Text-to-speech settings.", "यह भाषा आपके फ़ोन की अपनी आवाज़ में पढ़ी जाती है। आवाज़ न आए तो फ़ोन की टेक्स्ट-टू-स्पीच सेटिंग में इसे इंस्टॉल करें।"), color = Mist, style = MaterialTheme.typography.bodySmall)
        } else when (neural.state) {
            NeuralNarrator.State.LOADING, NeuralNarrator.State.IDLE -> {
                Text(app.t("Waking the storytellers…", "कहानी सुनाने वाले जाग रहे हैं…"), color = Mist, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            }
            NeuralNarrator.State.FAILED ->
                Text("The storyteller voices could not start on this device, so the phone’s own voice will read.", color = Rose, style = MaterialTheme.typography.bodySmall)
            NeuralNarrator.State.READY -> {}
        }
        // The recorded storytellers first: they are the best voices where a language has them.
        STORY_VOICES.withIndex().sortedBy { if (it.value.engine == RECORDED_VOICE) 0 else 1 }.forEach { (i, v) ->
            if (v.lang != app.lang || v.engine == RETIRED_VOICE) return@forEach
            val selected = app.voice == i
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (selected) Gold.copy(alpha = 0.14f) else CardBlue)
                    .border(1.5.dp, if (selected) Gold else CardBlue, RoundedCornerShape(18.dp))
                    .clickable { app.chooseVoice(i) }
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    if (selected) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Gold)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.name, style = MaterialTheme.typography.titleMedium)
                    Text(v.blurb, color = Mist, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = {
                    app.playing = false
                    job?.cancel()
                    if (previewing == i) previewing = -1
                    else {
                        previewing = i
                        job = scope.launch {
                            try {
                                // Only the storytellers that run on the phone greet the child by name: the phone's own
                                // voice may be an online one, and the name must never leave the device.
                                val hello = when (v.lang) {
                                    // The Hindi storytellers run on the phone too, so they may use the name.
                                    Lang.HI -> "नमस्ते। चलो, साथ में एक कहानी सुनते हैं।"
                                    Lang.MR -> "नमस्कार. चला, आपण एक गोष्ट ऐकूया."
                                    Lang.GU -> "નમસ્તે. ચાલો, આપણે એક વાર્તા સાંભળીએ."
                                    Lang.TA -> "வணக்கம். வா, நாம் ஒரு கதை கேட்போம்."
                                    Lang.TE -> "నమస్తే. రా, మనం ఒక కథ విందాం."
                                    Lang.BN -> "নমস্কার। চলো, আমরা একটা গল্প শুনি।"
                                    Lang.KN -> "ನಮಸ್ಕಾರ. ಬಾ, ನಾವು ಒಂದು ಕಥೆ ಕೇಳೋಣ."
                                    Lang.ML -> "നമസ്കാരം. വരൂ, നമുക്ക് ഒരു കഥ കേൾക്കാം."
                                    Lang.PA -> "ਨਮਸਤੇ। ਆਓ, ਆਪਾਂ ਇੱਕ ਕਹਾਣੀ ਸੁਣੀਏ।"
                                    Lang.EN -> "Hello ${app.childName.ifBlank { "there" }}. I am ${v.name}. Shall we read a story together?"
                                }
                                val heard = if (v.engine == RECORDED_VOICE) neural.recorded.hello(v.recording!!, v.lang) else neural.speak(hello, v, v.pace) { _, _ -> }
                                if (!heard) narrator.speak(hello, app.slowVoice, v.lang.locale) { _, _ -> }
                            } finally {
                                if (previewing == i) previewing = -1
                            }
                        }
                    }
                }) {
                    when {
                        previewing == i && neural.buffering -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        previewing == i -> Icon(Icons.Filled.Stop, contentDescription = "Stop ${v.name}")
                        else -> Icon(Icons.Filled.PlayArrow, contentDescription = "Hear ${v.name}")
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(app.t("Extra-slow reading", "और धीरे पढ़ें"), style = MaterialTheme.typography.titleMedium)
                Text(app.t("A gentler pace for very sleepy listeners.", "नींद से भरी आँखों के लिए और धीमी रफ़्तार।"), color = Mist, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = app.slowVoice, onCheckedChange = { app.setSlow(it) })
        }
    }
}

/**
 * Saves every recorded story read by the chosen storyteller (in English, the stories about the child too), so the whole library
 * plays without the internet (otherwise each story downloads the first time it is played).
 */
@Composable
private fun SaveForOffline(app: AppState, rec: RecordedStory, voice: String) {
    val lang = app.lang
    val stories = remember(lang) {
        // The text as recorded: the stories about the child keep `{name}`, which the phone fills in.
        (ClassicTales.stories + StoryLibrary.stories).filter { it.has(lang) }.map { s -> s.id to s.pages(lang).map { it.text(lang) } }
    }
    val key = "$voice/${lang.name}"
    val busy = rec.saving == key
    val count = remember(key, rec.saved, rec.saving) { rec.savedCount(voice, lang, stories) }
    val all = count == stories.size
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBlue).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        busy -> if (lang == Lang.EN) "Saving the stories…" else app.t("Saving stories…", "कहानियाँ सहेजी जा रही हैं…")
                        all -> if (lang == Lang.EN) "All the stories are saved on this phone." else app.t("All stories are saved on this phone.", "सारी कहानियाँ इस फ़ोन पर सहेजी हुई हैं।")
                        rec.saveFailed == key -> app.t("Could not save. Check the internet and try again.", "सहेजा नहीं जा सका। इंटरनेट देखकर फिर कोशिश करें।")
                        else -> if (lang == Lang.EN) "Save all the stories for listening without internet" else app.t("Save all stories for listening without internet", "सारी कहानियाँ बिना इंटरनेट सुनने के लिए सहेजें")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (rec.saveFailed == key && !busy && !all) Rose else Cream,
                )
                val size = if (all) "${rec.savedMb(voice, lang)} MB" else when (lang) { Lang.HI -> "≈ 60 MB"; Lang.EN -> "≈ 80 MB"; else -> "≈ 15 MB" }
                Text("$count / ${stories.size} · $size", color = Mist, style = MaterialTheme.typography.bodySmall)
            }
            when {
                busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                all -> TextButton(onClick = { rec.removeSaved(voice, lang) }) { Text(app.t("Remove", "हटाएँ")) }
                rec.saveFailed == key -> TextButton(onClick = { rec.saveAll(voice, lang, stories) }) { Text(app.t("Try again", "फिर कोशिश करें")) }
                else -> TextButton(onClick = { rec.saveAll(voice, lang, stories) }) { Text(app.t("Save", "सहेजें")) }
            }
        }
        if (busy) LinearProgressIndicator(progress = { rec.saved / stories.size.toFloat() }, modifier = Modifier.fillMaxWidth().clip(CircleShape))
    }
}
