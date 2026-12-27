package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun TargetLanguagePicker(target:Target,enabled:Boolean=true,choose:(Target)->Unit) {
    var expanded by remember {mutableStateOf(false)}
    TargetLanguagePicker(target,enabled,expanded,{expanded=it},choose)
}

@Composable internal fun TargetLanguagePicker(target:Target,enabled:Boolean,expanded:Boolean,setExpanded:(Boolean)->Unit,choose:(Target)->Unit) {
    val c=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("Zielsprache",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surfaceContainerLow)
            .clickable(enabled=enabled,role=Role.Button,onClickLabel="Zielsprache ändern") {setExpanded(!expanded)}
            .heightIn(min=52.dp).padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Glyph("translate",Modifier.size(20.dp))
            Text(target.name,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,
                color=if(enabled)c.primary else c.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(enabled) Glyph(if(expanded)"up" else "down",Modifier.size(18.dp))
        }
        Text("Quellsprache wird automatisch erkannt. Sprachqualität hängt vom ausgewählten Modell ab.",style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
        if(enabled && expanded) {
            var query by remember {mutableStateOf("")}
            val matches=remember(query) {Target.search(query)}
            TextField(query,{query=it.take(80)},Modifier.fillMaxWidth(),singleLine=true,
                placeholder={Text("Sprache suchen")},shape=RoundedCornerShape(18.dp),
                colors=TextFieldDefaults.colors(focusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent))
            if(matches.isEmpty()) Text("Keine passende Sprache",style=MaterialTheme.typography.bodySmall)
            else LazyColumn(Modifier.fillMaxWidth().heightIn(max=232.dp).selectableGroup()) {
                items(matches,key={it.code}) { choice ->
                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                        .selectable(choice==target,role=Role.RadioButton,onClick={setExpanded(false);if(choice!=target)choose(choice)})
                        .padding(horizontal=8.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(selected=choice==target,onClick=null)
                        Column(Modifier.weight(1f).padding(start=10.dp)) {
                            Text(choice.name,style=MaterialTheme.typography.bodyMedium)
                            Text(listOf(choice.nativeName.takeIf {it!=choice.name},choice.code).filterNotNull().joinToString(" · "),
                                style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
