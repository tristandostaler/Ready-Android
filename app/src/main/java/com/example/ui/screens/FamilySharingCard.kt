package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.FamilySharing
import com.example.ui.components.ReadyCard

/** What the switch covers, as "your position, the MeshCore radio and nearby phones". */
internal fun sharedThings(s: FamilySharing): String =
    listOfNotNull("your position".takeIf { s.position }, "the MeshCore radio".takeIf { s.radio }, "the handheld radio".takeIf { s.handheld }, "nearby phones".takeIf { s.near }, "Bitchat".takeIf { s.bitchat })
        .let { if (it.size < 2) it.joinToString() else it.dropLast(1).joinToString(", ") + " and " + it.last() }

/** One switch for the position, the radio, Bitchat and nearby phones. What was chosen for each comes back with it. */
@Composable
internal fun FamilySharingCard(sharing: FamilySharing, onChange: (Boolean) -> Unit) {
    val things = sharedThings(sharing)
    ReadyCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Family sharing", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (!sharing.off) "On: $things. Turn it off to save battery; your choices are kept."
                    else if (things.isEmpty()) "Off."
                    else "Off, to save battery. Turning it on brings back $things, as you set it up.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(!sharing.off, onChange, Modifier.testTag("family_sharing_switch"))
        }
    }
}

/** Says on a page that [FamilySharing] is off, with the way to turn it on. */
@Composable
internal fun SharingOffNote(text: String, onResume: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().testTag("family_sharing_off"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onResume, Modifier.testTag("family_sharing_resume")) { Text("Turn on") }
    }
}
