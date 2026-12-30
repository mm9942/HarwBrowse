package dev.harwbrowse

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Render in the IME-inset bottom box. Measure the input separately from the result panel
// so the panel overlays the page without resizing the underlying WebView.
@Composable
internal fun BrowserOmnibox(
    address: String,
    sources: () -> OmniSources,
    options: SharedPreferences,
    networkReady: Boolean,
    choose: (OmniChoice) -> Boolean,
    dismiss: () -> Unit,
    dockHeight: (Int) -> Unit,
    count: Int,
    hasSite: Boolean,
    canNew: Boolean,
    chromeAction: (String) -> Unit
) {
    val context = sources()
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(address, TextRange(0, address.length))) }
    var selected by remember { mutableStateOf<OmniChoice?>(null) }
    var edited by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var groupFocused by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var finished by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var prefs by remember(options) { mutableStateOf(OmniPreferences.read(options)) }
    var editVersion by remember { mutableStateOf(0) }
    val query = value.text
    val local = remember(query, context, prefs.engine) { Omnibox.rows(query, context, prefs.engine) }
    val eligible = focused && !settings && networkReady && !finished &&
        Omnibox.canRequest(query, context, prefs.engine, prefs.remote, edited, value.composition != null)
    val version = editVersion
    var attempt by remember(version, eligible, prefs, context.currentId, context.scope) { mutableStateOf(0) }
    var outcome by remember(version, eligible, prefs, context.currentId, context.scope) {
        mutableStateOf<OmniRemoteResult?>(null)
    }
    val loading = attempt > 0 && outcome == null
    LaunchedEffect(version, eligible, prefs, context.currentId, context.scope, attempt) {
        if (!eligible || attempt == 0) return@LaunchedEffect
        val now = sources()
        outcome = if (version == editVersion && query == value.text && focused &&
            !settings && !finished && prefs == OmniPreferences.read(options) &&
            now.currentId == context.currentId && now.scope == context.scope) {
            OmniboxRemote.fetch(query, now, prefs, edited, value.composition != null)
        } else OmniRemoteResult.Denied
    }
    val replies = (outcome as? OmniRemoteResult.Suggestions)?.items
    val rows = remember(local, replies, context, query, prefs) {
        if (replies.isNullOrEmpty()) local else Omnibox.rows(query, context, prefs.engine, replies.orEmpty())
    }
    val highlighted = Omnibox.resolve(query, rows, selected)
    val list = rememberLazyListState()
    LaunchedEffect(highlighted, query) {
        val index = rows.indexOfFirst { it.choice == highlighted }
        if (index >= 0) list.scrollToItem(index)
    }
    fun finish(cancel: Boolean) {
        if (finished) return
        finished = true
        keyboard?.hide()
        manager.clearFocus(force = true)
        if (cancel) dismiss()
    }
    fun submit(clicked: OmniChoice? = null) {
        if (finished || settings) return
        val current = sources()
        val input = value.text
        val live = Omnibox.rows(input, current, prefs.engine, if (input == query) replies.orEmpty() else emptyList())
        val choice = Omnibox.resolve(input, live, clicked ?: selected)
        val failure = when {
            current.scope != context.scope || current.currentId != context.currentId ||
                prefs != OmniPreferences.read(options) -> "Auswahl nicht mehr verfügbar"
            live.isEmpty() -> "HTTPS-Ziel nicht verfügbar"
            choice == null && clicked == null && selected == null -> "Bitte einen Vorschlag auswählen"
            choice == null -> "Auswahl nicht mehr verfügbar"
            !choose(choice) -> "Ziel konnte nicht geöffnet werden"
            else -> null
        }
        if (failure != null) {
            error = failure
            selected = null
            focus.requestFocus()
            return
        }
        finish(false)
    }
    fun change(next: TextFieldValue, typed: Boolean) {
        if (next.text != value.text) {
            editVersion++
            selected = null
            edited = typed
            error = null
        }
        value = next
    }
    LaunchedEffect(groupFocused) {
        if (groupFocused) hadFocus = true
        else if (hadFocus && !settings && !finished) {
            // Let a pointer action on a row or the settings button complete first.
            withFrameNanos { }
            if (!groupFocused && !settings && !finished) finish(true)
        }
    }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val orientation = LocalConfiguration.current.orientation
    LaunchedEffect(settings, orientation, focused) {
        if (!settings && focused) {
            var wasOpen = false
            snapshotFlow { ime.getBottom(density) > 0 }.collect { visible ->
                if (!visible && wasOpen && !settings && focused) finish(true)
                wasOpen = visible
            }
        }
    }
    LaunchedEffect(settings) {
        if (!settings) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    if (settings) {
        fun closeSettings() {
            prefs = OmniPreferences.read(options)
            settings = false
            selected = null
            error = null
        }
        AlertDialog(onDismissRequest = ::closeSettings, title = { Text("Suche") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { OmniboxSettings(options) } },
            confirmButton = { TextButton(onClick = ::closeSettings) { Text("Fertig") } })
    }

    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth()
        .onFocusChanged { groupFocused = it.hasFocus }.focusGroup(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (rows.isNotEmpty() || eligible) {
            Surface(Modifier.weight(1f, fill = false).heightIn(max = 352.dp).fillMaxWidth().padding(horizontal = 10.dp),
                shape = RoundedCornerShape(22.dp), color = colors.surfaceContainerHigh,
                border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 4.dp) {
                LazyColumn(Modifier.fillMaxWidth(), state = list, reverseLayout = true,
                    contentPadding = PaddingValues(vertical = 4.dp)) {
                    itemsIndexed(rows) { _, row ->
                        OmniResult(row, highlighted == row.choice, { submit(row.choice) }) { completion ->
                            change(TextFieldValue(completion, TextRange(completion.length)), typed = false)
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    }
                    item {
                        TextButton(onClick = { settings = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                .semantics { contentDescription = "Suchmaschine und Vorschläge" }) {
                            Text("Suchmaschine und Vorschläge")
                        }
                    }
                    if (eligible) item {
                        TextButton(onClick = {
                            val now = sources()
                            if (version == editVersion && now.currentId == context.currentId &&
                                now.scope == context.scope && focused && !settings && !finished &&
                                prefs == OmniPreferences.read(options) &&
                                Omnibox.canRequest(value.text, now, prefs.engine, prefs.remote, edited,
                                    value.composition != null) &&
                                OmniRemoteResult.canStart(eligible, attempt > 0 && outcome == null, outcome)) {
                                outcome = null
                                attempt++
                            }
                        }, enabled = OmniRemoteResult.canStart(eligible, loading, outcome),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(when {
                                loading -> "Vorschläge werden geladen …"
                                outcome == null -> "Vorschläge abrufen · DuckDuckGo"
                                outcome == OmniRemoteResult.Empty -> "Keine passenden Online-Vorschläge"
                                outcome == OmniRemoteResult.Denied -> "Online-Vorschläge nicht zulässig"
                                outcome == OmniRemoteResult.TemporaryFailure ->
                                    "Online-Vorschläge fehlgeschlagen · Erneut versuchen"
                                else -> "Vorschläge von DuckDuckGo"
                            })
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().onSizeChanged { dockHeight(it.height) }) {
            if (error != null || (query.isNotBlank() && rows.isEmpty())) {
                Text(error ?: "Adresse oder Suchtext prüfen",
                    Modifier.padding(start = 16.dp, bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.error, style = MaterialTheme.typography.labelMedium)
            }
            AddressDockFrame(count, hasSite, canNew=canNew, menuActive = false, quickActive=false, action = { route ->
                if (!finished) {
                    finish(false)
                    chromeAction(route)
                }
            }) {
                BasicTextField(value, { change(it, typed = true) },
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(focus)
                        .onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            val key = event.key
                            val enter = key == Key.Enter || key == Key.NumPadEnter
                            val arrow = key == Key.DirectionUp || key == Key.DirectionDown
                            when {
                                key == Key.Escape -> {
                                    if (event.type == KeyEventType.KeyDown) finish(true)
                                    true
                                }
                                value.composition != null || (!arrow && !enter) -> false
                                event.type != KeyEventType.KeyDown -> true
                                arrow -> {
                                    val input = value.text
                                    val current = if (input == query) rows else Omnibox.rows(input, sources(), prefs.engine)
                                    val from = Omnibox.resolve(input, current, selected)
                                    selected = Omnibox.move(current, from, key == Key.DirectionUp)
                                    error = null
                                    true
                                }
                                else -> {
                                    if (event.nativeKeyEvent.repeatCount == 0) submit()
                                    true
                                }
                            }
                        }.semantics { contentDescription = "Vollständige Adresse" },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                    singleLine = true, cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go,
                        autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { submit() }, onSearch = { submit() }, onDone = { submit() }),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                            if (value.text.isEmpty()) Text("Adresse oder Suche", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,maxLines = 1, overflow = TextOverflow.Ellipsis)
                            inner()
                        }
                    })
            }
        }
    }
}

@Composable
private fun OmniResult(row: OmniRow, active: Boolean, choose: () -> Unit, fill: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val icon = when (row.kind) {
        OmniKind.Tab -> "tabs"
        OmniKind.Favorite -> "star"
        OmniKind.History -> "history"
        OmniKind.Address -> "browser"
        else -> "search"
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp).clip(RoundedCornerShape(16.dp))
        .background(if (active) colors.secondaryContainer else colors.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 56.dp).semantics { selected = active }
            .clickable(onClick = choose).padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalContentColor provides colors.primary) { Glyph(icon) }
            Column(Modifier.weight(1f)) {
                Text(row.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                    color = if (active) colors.onSecondaryContainer else colors.onSurface,
                    overflow = TextOverflow.Ellipsis)
                Text(row.detail, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    color = colors.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
            }
        }
        row.completion?.let { completion ->
            ActionIcon("edit", "Übernehmen: " + row.text) { fill(completion) }
        }
    }
}
