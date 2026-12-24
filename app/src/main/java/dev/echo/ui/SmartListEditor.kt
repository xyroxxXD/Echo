package dev.echo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import dev.echo.domain.usecase.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val playRules =
    listOf("Any" to 0, "Never" to SmartList.NEVER, "Played" to 1, "5 or more" to 5, "20 or more" to 20)
private val addedRules =
    listOf("Any time" to 0, "This week" to 7, "30 days" to 30, "90 days" to 90, "This year" to 365)
private val restRules =
    listOf("Any" to 0, "30 days" to 30, "90 days" to 90, "Half a year" to 182, "A year" to 365)
private val decadeRules =
    listOf("Any" to 0) + (2020 downTo 1950 step 10).map { "${it}s" to it }
private val limitRules = listOf("All" to 0, "25" to 25, "50" to 50, "100" to 100, "250" to 250)

/** Creates or edits a playlist that fills itself from rules, with a live preview. */
@Composable
fun SmartListEditor(start: SmartList?) {
    val vm = VM.current
    val nav = Nav.current
    val db = DB.current
    var draft by remember {
        mutableStateOf(start ?: SmartList(UUID.randomUUID().toString(), ""))
    }
    val genres =
        remember(db.tracks) {
            db.groups("Genres").sortedByDescending { it.items.size }.take(40).map { it.title }
        }
    var found by remember { mutableStateOf<Shelf?>(null) }
    LaunchedEffect(db, draft) {
        found =
            withContext(Dispatchers.Default) {
                Shelf("", db.matching(draft, System.currentTimeMillis()), "Smart", draft.key)
            }
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight(.86f)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            OutlinedTextField(
                draft.name,
                { draft = draft.copy(name = it.take(80)) },
                Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                singleLine = true,
                shape = CardShape,
                placeholder = { Text("Name, such as Forgotten favorites") },
            )
            RuleTitle("Only include")
            Row(
                Modifier.padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    draft.favorites,
                    { draft = draft.copy(favorites = !draft.favorites) },
                    { Text("Favorites") },
                )
                FilterChip(
                    draft.lossless,
                    { draft = draft.copy(lossless = !draft.lossless) },
                    { Text("Lossless files") },
                )
            }
            Rule("Plays", playRules, draft.plays) { draft = draft.copy(plays = it) }
            Rule("Added", addedRules, draft.added) { draft = draft.copy(added = it) }
            Rule("Not played for", restRules, draft.rested) { draft = draft.copy(rested = it) }
            Rule("Decade", decadeRules, draft.decade) { draft = draft.copy(decade = it) }
            if (genres.isNotEmpty()) {
                RuleTitle("Genres")
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Keep chosen genres visible, even if the library no longer has them.
                    items((draft.genres + genres).toList()) { name ->
                        val on = name in draft.genres
                        FilterChip(
                            on,
                            {
                                draft =
                                    draft.copy(
                                        genres =
                                            if (on) draft.genres - name else draft.genres + name
                                    )
                            },
                            { Text(name) },
                        )
                    }
                }
            }
            RuleTitle("Order")
            Chips(SmartList.orders, draft.order, true) { draft = draft.copy(order = it) }
            Rule("Songs", limitRules, draft.limit) { draft = draft.copy(limit = it) }
            Spacer(Modifier.height(18.dp))
        }
        val preview = found
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (preview != null) ShelfArt(preview, Modifier.size(52.dp), 12)
            Names(
                if (preview == null) "Looking…"
                else if (preview.items.isEmpty()) "No songs yet"
                else trackCount(preview.items.size),
                if (preview?.items.isNullOrEmpty()) "Matching songs will appear on their own"
                else clock(preview!!.duration),
                Modifier.weight(1f).padding(horizontal = 13.dp),
            )
            Button(
                {
                    vm.saveSmart(draft.copy(name = draft.name.trim()))
                    nav.sheet = ""
                },
                enabled = draft.name.isNotBlank(),
            ) {
                Text("Save")
            }
        }
    }
}

@Composable
private fun RuleTitle(text: String) {
    Label(text, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp), size = 14)
}

@Composable
private fun Rule(title: String, options: List<Pair<String, Int>>, value: Int, set: (Int) -> Unit) {
    RuleTitle(title)
    Chips(
        options.map { it.first },
        (options.firstOrNull { it.second == value } ?: options.first()).first,
        true,
    ) { name ->
        set(options.first { it.first == name }.second)
    }
}
