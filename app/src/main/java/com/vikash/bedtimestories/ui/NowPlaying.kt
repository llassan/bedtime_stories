package com.vikash.bedtimestories.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vikash.bedtimestories.AppState
import com.vikash.bedtimestories.Screen
import com.vikash.bedtimestories.audio.ReadAloud

/** The story still being read after the listener went back to the list: tap to return, or pause it. */
@Composable
fun NowPlaying(app: AppState, player: ReadAloud) {
    val id = app.listeningTo ?: return
    val story = app.story(id) ?: return
    val pageCount = story.pages(app.lang).size
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(NightSoft)
            .border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            .clickable { app.go(Screen.Reader(id)) }
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Suppress("DEPRECATION")
        Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = Gold, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.title(story), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${app.t("Now playing", "अभी चल रही है")} · ${(player.page + 1).coerceAtMost(pageCount)} / $pageCount",
                color = Mist,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        FilledIconButton(
            onClick = { app.playing = false },
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Gold, contentColor = NightSoft),
            modifier = Modifier.size(44.dp).clip(CircleShape),
        ) { Icon(Icons.Filled.Pause, contentDescription = app.t("Pause", "रोकें")) }
    }
}
