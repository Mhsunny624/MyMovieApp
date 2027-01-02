package com.mymovieapp.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.mymovieapp.app.LibraryItem
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.blur
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Sort
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.mymovieapp.app.LOOSE_SOURCE
import com.mymovieapp.app.LibraryViewModel
import com.mymovieapp.app.data.isSeries

/** TV: when the remote moves focus off screen, scroll quickly instead of with the slow default animation. */
@OptIn(ExperimentalFoundationApi::class)
private val FastBringIntoView = object : BringIntoViewSpec {
    override val scrollAnimationSpec: AnimationSpec<Float> = tween(durationMillis = 90, easing = LinearEasing)
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        return when {
            offset >= 0f && trailing <= containerSize -> 0f
            offset < 0f && trailing > containerSize -> 0f
            kotlin.math.abs(offset) < kotlin.math.abs(trailing - containerSize) -> offset
            else -> trailing - containerSize
        }
    }
}

enum class SortBy(val label: String) { RECENT("Recently added"), TITLE("Title A–Z"), YEAR("Year") }
enum class Filt(val label: String) { ALL("All"), UNWATCHED("Unwatched"), WATCHED("Watched") }

@Composable
fun <T> MenuChip(label: String, icon: ImageVector, options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true }, label = { Text(label) }, modifier = Modifier.focusHighlight(RoundedCornerShape(16.dp)),
            leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
            colors = AssistChipDefaults.assistChipColors(containerColor = CardBg, labelColor = Color.White, leadingIconContentColor = Color.White),
            border = null, shape = RoundedCornerShape(16.dp)
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { onPick(o); open = false }) }
        }
    }
}
/** "All sources / <folder>" picker. Hidden when there is only one place to choose from. */
@Composable
fun SourceChip(vm: LibraryViewModel) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    val loose by vm.looseCount.collectAsStateWithLifecycle()
    val sel by vm.sourceFilter.collectAsStateWithLifecycle()
    val options = buildList<Pair<String?, String>> {
        add(null to "All sources")
        folders.forEach { add(it.uri to it.name) }
        if (loose > 0) add(LOOSE_SOURCE to "Individual videos")
    }
    if (options.size <= 2) return
    val label = options.firstOrNull { it.first == sel }?.second ?: "All sources"
    MenuChip(label.take(24), Icons.Filled.Folder, options, { it.second }) { vm.setSource(it.first) }
}
/** "Category" picker: the folders inside the source (Trans, Interracial, …). Hidden when the videos have no sub-folders. */
@Composable
fun FolderChip(vm: LibraryViewModel) {
    val opts by vm.folderOptions.collectAsStateWithLifecycle()
    val sel by vm.folderFilter.collectAsStateWithLifecycle()
    LaunchedEffect(opts, sel) { if (sel != null && opts.none { it.first == sel }) vm.setFolder(null) }
    if (opts.isEmpty()) return
    val options = buildList<Pair<String?, String>> {
        add(null to "All categories")
        opts.forEach { (p, n) -> add(p to ("    ".repeat(p.count { it == '/' }) + p.substringAfterLast('/') + "  ($n)")) }
    }
    val label = sel?.substringAfterLast('/') ?: "Category"
    MenuChip(label.take(24), Icons.Filled.Folder, options, { it.second }) { vm.setFolder(it.first) }
}
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, nav: NavController) {
    val shelf by vm.shelf.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val thumbMsg by vm.thumbProgress.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(vm.prefs.uiInt("tab", 0)) }
    var sort by rememberSaveable { mutableStateOf(SortBy.values().getOrElse(vm.prefs.uiInt("sort", 0)) { SortBy.RECENT }) }
    var filt by rememberSaveable { mutableStateOf(Filt.values().getOrElse(vm.prefs.uiInt("filt", 0)) { Filt.ALL }) }
    var decade by rememberSaveable { mutableIntStateOf(vm.prefs.uiInt("decade", 0)) }
    LaunchedEffect(tab, sort, filt, decade) {
        vm.prefs.setUiInt("tab", tab); vm.prefs.setUiInt("sort", sort.ordinal); vm.prefs.setUiInt("filt", filt.ordinal); vm.prefs.setUiInt("decade", decade)
    }
    val gridState = rememberLazyGridState()
    val tv = LocalIsTv.current
    val pullState = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    val performers by vm.performers.collectAsStateWithLifecycle()
    val hasPerformers = performers.isNotEmpty()
    LaunchedEffect(hasPerformers) { if (!hasPerformers && tab == 3) tab = 0 }

    val maxTab = if (hasPerformers) 3 else 2
    // Scroll spot per tab: kept for the whole app run (so Back from a title returns to the same place) and saved for the next launch.
    val scrollMem = remember { LibScroll.load(vm.prefs) }
    var restoring by remember { mutableStateOf(true) }
    val tabNow by rememberUpdatedState(tab)
    LaunchedEffect(Unit) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }.collect { pos ->
            if (restoring) return@collect
            scrollMem[tabNow] = pos
            kotlinx.coroutines.delay(500)
            LibScroll.save(vm.prefs, scrollMem)
        }
    }
    LaunchedEffect(tab) {
        restoring = true
        val (idx, off) = scrollMem[tab] ?: (0 to 0)
        if (idx > 0) {
            // wait until the list has filled in far enough, then jump
            kotlinx.coroutines.withTimeoutOrNull(4000) { snapshotFlow { gridState.layoutInfo.totalItemsCount }.first { it > idx } }
        }
        try { gridState.scrollToItem(idx, off) } catch (_: Throwable) {}
        kotlinx.coroutines.delay(150)
        restoring = false
    }

    val wantSeries = tab == 1
    val all = remember(shelf, wantSeries) { shelf.items.filter { it.title.isSeries == wantSeries } }
    val decades = remember(all) { all.mapNotNull { it.title.year }.map { it / 10 * 10 }.distinct().sortedDescending() }
    val list = remember(all, query, filt, sort, decade) {
        all
            .filter { decade == 0 || ((it.title.year ?: -1) / 10 * 10) == decade }
            .filter { query.isBlank() || it.title.name.contains(query.trim(), ignoreCase = true) }
            .filter { when (filt) { Filt.ALL -> true; Filt.UNWATCHED -> !it.watched; Filt.WATCHED -> it.watched } }
            .let { l ->
                when (sort) {
                    SortBy.RECENT -> l.sortedByDescending { it.title.addedAt }
                    SortBy.TITLE -> l.sortedBy { it.title.name.lowercase() }
                    SortBy.YEAR -> l.sortedByDescending { it.title.year ?: 0 }
                }
            }
    }
    // Home extras above the grid (only when nothing is searched or filtered): a banner and "Continue watching".
    val homeOn = query.isBlank() && filt == Filt.ALL && decade == 0 && all.isNotEmpty()
    val contAll = remember(all) { all.filter { (it.progress > 0f || it.nextUp) && !it.watched }.sortedByDescending { it.lastWatched }.take(15) }
    val resumeHero = contAll.isNotEmpty()
    val heroItem = if (!homeOn) null else contAll.firstOrNull() ?: all.maxByOrNull { it.title.addedAt }
    // The banner is the latest unfinished video; the row lists the rest, and only once there are enough to be worth a row.
    val contRow = if (resumeHero) contAll.drop(1).let { if (it.size >= 3) it else emptyList() } else contAll
    val recentRow = remember(all, heroItem, contRow) {
        val skip = (contRow.map { it.title.id } + listOfNotNull(heroItem?.title?.id)).toSet()
        all.filter { it.title.id !in skip }.sortedByDescending { it.title.addedAt }.take(15)
    }
    val favRow = remember(all) { all.filter { it.title.favorite }.sortedBy { it.title.name.lowercase() }.take(30) }
    val showFav = homeOn && favRow.isNotEmpty()
    val tonight = remember(all) {
        val seed = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.YEAR) * 400 + it.get(java.util.Calendar.DAY_OF_YEAR) }
        all.filter { !it.watched && it.progress == 0f && !it.nextUp }.sortedByDescending { it.title.rating ?: 0.0 }.take(40)
            .shuffled(kotlin.random.Random(seed)).take(10)
    }
    val showTonight = homeOn && tonight.size >= 6
    val tagRows = remember(all) {
        all.flatMap { i -> i.title.tags.split(",").filter { it.isNotBlank() }.map { it to i } }
            .groupBy({ it.first }, { it.second }).entries.sortedByDescending { it.value.size }.take(3)
            .map { it.key to it.value.sortedBy { x -> x.title.name.lowercase() }.take(30) }
    }
    val showRecent = homeOn && recentRow.size >= 4 && all.size > 20
    val headerCount = if (!homeOn) 0 else (if (heroItem != null) 1 else 0) + (if (contRow.isNotEmpty()) 2 else 0) + (if (showRecent) 2 else 0) + (if (showFav) 2 else 0) + (if (showTonight) 2 else 0) + (if (homeOn) tagRows.size * 2 else 0) + 1



    var castOpen by remember { mutableStateOf(false) }
    if (castOpen) CastDialog(vm, null, false, pad = true) { castOpen = false }
    CompositionLocalProvider(if (tv) LocalBringIntoViewSpec provides FastBringIntoView else LocalBringIntoViewSpec provides LocalBringIntoViewSpec.current) {
    var swipeDx by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.fillMaxSize().then(
            if (tv) Modifier else Modifier.pointerInput(tab, maxTab) {
                detectHorizontalDragGestures(
                    onDragStart = { swipeDx = 0f },
                    onDragEnd = {
                        if (swipeDx < -200f && tab < maxTab) tab += 1
                        else if (swipeDx > 200f && tab > 0) tab -= 1
                        swipeDx = 0f
                    },
                    onDragCancel = { swipeDx = 0f },
                    onHorizontalDrag = { _, dx -> swipeDx += dx }
                )
            }
        )
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp).fillMaxWidth()
                .clip(RoundedCornerShape(20.dp)).background(CardBg).padding(6.dp)
        ) {
            (listOf("Films", "Series", "Web") + if (hasPerformers) listOf("Performers") else emptyList()).forEachIndexed { i, label ->
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if (tab == i) Accent else Color.Transparent)
                        .focusHighlight(RoundedCornerShape(14.dp), ring = if (tab == i) Color.White else Accent).clickable { tab = i }.padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) { Text(label, color = if (tab == i) Color.Black else Muted, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)) }
            }
        }
        if (tab == 2) {
            Box(Modifier.weight(1f).fillMaxWidth()) { WebScreen(vm, nav, embedded = true) }
        } else if (tab == 3 && hasPerformers) {
            Box(Modifier.weight(1f).fillMaxWidth()) { PerformersGrid(vm, nav) }
        } else {
        Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(if (wantSeries) "Series" else "Films", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.width(10.dp))
            Text("${all.size}", color = Muted, modifier = Modifier.padding(bottom = 6.dp))
            Spacer(Modifier.weight(1f))
            if (!LocalIsTv.current) IconButton(onClick = { castOpen = true }) {
                Icon(Icons.Filled.SettingsRemote, contentDescription = "TV remote")
            }
            IconButton(onClick = {
                val pick = list.filter { !it.watched }.ifEmpty { list }.randomOrNull()
                if (pick != null) vm.openTitle(pick.title) { nav.navigate(it) }
            }) {
                Icon(Icons.Filled.Casino, contentDescription = "Surprise me")
            }
        }
        if (!LocalIsTv.current) OutlinedTextField(
            value = query, onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search ${if (wantSeries) "series" else "films"}", color = Muted) },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Muted) },
trailingIcon = {
                Row {
                    val ctxV = androidx.compose.ui.platform.LocalContext.current
                    val voice = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
                        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { query = it }
                    }
                    IconButton(onClick = {
                        try { voice.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)) }
                        catch (_: Throwable) { android.widget.Toast.makeText(ctxV, "Voice search isn't available on this device", android.widget.Toast.LENGTH_SHORT).show() }
                    }) { Icon(Icons.Filled.Mic, "Voice search") }
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = CardBg, focusedContainerColor = CardBg,
                unfocusedBorderColor = Color.Transparent, focusedBorderColor = Accent
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SourceChip(vm)
            FolderChip(vm)
            MenuChip("Sort: " + when (sort) { SortBy.RECENT -> "Recent"; SortBy.TITLE -> "A–Z"; SortBy.YEAR -> "Year" }, Icons.Filled.Sort,
                SortBy.values().toList(), { when (it) { SortBy.RECENT -> "Recently added"; SortBy.TITLE -> "Title A–Z"; SortBy.YEAR -> "Year, newest first" } }) { sort = it }
            MenuChip(if (filt == Filt.ALL) "Show: All" else filt.label, Icons.Filled.FilterList, Filt.values().toList(), { it.label }) { filt = it }
            if (decades.size > 1) MenuChip(if (decade == 0) "Year" else "${decade}s", Icons.Filled.DateRange, listOf(0) + decades, { if (it == 0) "Any year" else "${it}s" }) { decade = it }
        }
        thumbMsg?.let { Text(it, color = Muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 20.dp)) }
        if (!shelf.loaded && shelf.items.isEmpty()) {
            val tr = androidx.compose.animation.core.rememberInfiniteTransition(label = "libLoading")
            val a by tr.animateFloat(0.04f, 0.14f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse), label = "a")
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = GridCells.Adaptive(if (tv) 115.dp else 90.dp), userScrollEnabled = false,
                contentPadding = PaddingValues(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(12) { Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(CardBg).background(Color.White.copy(alpha = a))) }
            }
        } else if (all.isEmpty() && query.isBlank() && shelf.items.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Welcome to MyMovieApp", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text("Start by adding a folder of videos, or a network share. Posters appear once you add a free TMDB key.", color = Muted)
                androidx.compose.material3.Button(onClick = { nav.navigate("settings/libraries") }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().focusHighlight(RoundedCornerShape(16.dp))) { Text("Add videos") }
                androidx.compose.material3.OutlinedButton(onClick = { nav.navigate("settings/livetv") }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().focusHighlight(RoundedCornerShape(16.dp))) { Text("Add Live TV playlist") }
            }
        } else if (list.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (all.isEmpty()) "No ${if (wantSeries) "series" else "films"} yet. Add a folder in Settings."
                    else if (query.isNotBlank()) "No matches for \"${query.trim()}\"." else "Nothing matches this filter.",
                    color = Muted, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                if (all.isNotEmpty()) androidx.compose.material3.OutlinedButton(
                    onClick = { query = ""; filt = Filt.ALL; decade = 0 }, shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.focusHighlight(RoundedCornerShape(16.dp))
                ) { Text("Clear search and filters") }
            }
        } else {
            val gridBody: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(if (LocalIsTv.current) 115.dp else 90.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (homeOn) {
                        heroItem?.let { h -> item(key = "hero", span = { GridItemSpan(maxLineSpan) }) { HeroBanner(vm, nav, h, resumeHero) } }
                        if (contRow.isNotEmpty()) {
                            item(key = "contH", span = { GridItemSpan(maxLineSpan) }) { HomeSectionTitle(if (resumeHero) "More to resume" else "Continue watching") }
                            item(key = "contR", span = { GridItemSpan(maxLineSpan) }) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowItems(contRow, key = { it.title.id }) { c -> TitleCard(vm, nav, c, Modifier.width(if (tv) 120.dp else 100.dp)) }
                                }
                            }
                        }
                        if (showFav) {
                            item(key = "favH", span = { GridItemSpan(maxLineSpan) }) { HomeSectionTitle("My list") }
                            item(key = "favR", span = { GridItemSpan(maxLineSpan) }) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowItems(favRow, key = { it.title.id }) { c -> TitleCard(vm, nav, c, Modifier.width(if (tv) 120.dp else 100.dp)) }
                                }
                            }
                        }
                        if (showTonight) {
                            item(key = "tonH", span = { GridItemSpan(maxLineSpan) }) { HomeSectionTitle("Tonight's pick") }
                            item(key = "tonR", span = { GridItemSpan(maxLineSpan) }) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowItems(tonight, key = { it.title.id }) { c -> TitleCard(vm, nav, c, Modifier.width(if (tv) 120.dp else 100.dp)) }
                                }
                            }
                        }
                        if (homeOn) tagRows.forEach { (tag, rowList) ->
                            item(key = "tagH$tag", span = { GridItemSpan(maxLineSpan) }) { HomeSectionTitle(tag) }
                            item(key = "tagR$tag", span = { GridItemSpan(maxLineSpan) }) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowItems(rowList, key = { it.title.id }) { c -> TitleCard(vm, nav, c, Modifier.width(if (tv) 120.dp else 100.dp)) }
                                }
                            }
                        }
                        if (showRecent) {
                            item(key = "recH", span = { GridItemSpan(maxLineSpan) }) { HomeSectionTitle("Recently added") }
                            item(key = "recR", span = { GridItemSpan(maxLineSpan) }) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowItems(recentRow, key = { it.title.id }) { c -> TitleCard(vm, nav, c, Modifier.width(if (tv) 120.dp else 100.dp)) }
                                }
                            }
                        }
                        item(key = "allH", span = { GridItemSpan(maxLineSpan) }) { HomeSectionTitle(if (wantSeries) "All series" else "All films") }
                    }
                    items(list, key = { it.title.id }) { item -> TitleCard(vm, nav, item) }
                }
                FastScroller(
                    itemCount = list.size,
                    firstVisible = { (gridState.firstVisibleItemIndex - headerCount).coerceAtLeast(0) },
                    scrolling = gridState.isScrollInProgress,
                    onJump = { i -> scope.launch { gridState.scrollToItem(i + headerCount) } },
                    modifier = Modifier.align(Alignment.TopEnd)
                )
            }
            // TV has no pulling: a plain Box avoids the pull-to-refresh layers (lighter, no stray overlay while the screen opens).
            if (tv) {
                // A big soft backdrop of the focused title fades in behind the shelves once focus has settled.
                var focused by remember { mutableStateOf<LibraryItem?>(null) }
                var shownBd by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(focused) {
                    delay(300)
                    shownBd = focused?.title?.let { it.backdropUrl ?: it.posterUrl }
                }
                Box(Modifier.weight(1f).fillMaxWidth().background(Bg)) {
                    androidx.compose.animation.Crossfade(targetState = shownBd, animationSpec = androidx.compose.animation.core.tween(700), label = "hero") { u ->
                        if (u != null) Box(Modifier.fillMaxSize()) {
                            coil.compose.AsyncImage(
                                model = u, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().softBlur(28)
                            )
                            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Bg, Bg.copy(alpha = 0.78f), Bg.copy(alpha = 0.55f)))))
                            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Bg.copy(alpha = 0.3f), Bg))))
                        }
                    }
                    CompositionLocalProvider(LocalPosterFocus provides { it: LibraryItem -> focused = it }) { gridBody() }
                }
            }
            else PullToRefreshBox(
                isRefreshing = busy != null,
                onRefresh = { if (busy == null) vm.rescanAll() },
                state = pullState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullState, isRefreshing = busy != null, modifier = Modifier.align(Alignment.TopCenter)
                    )
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                content = gridBody
            )
        }
        }
    }
    }
}


/** Remembers where each tab was scrolled to (index, pixel offset): for the app run, and saved for the next launch. */
object LibScroll {
    private var mem: HashMap<Int, Pair<Int, Int>>? = null
    fun load(p: com.mymovieapp.app.data.Prefs): HashMap<Int, Pair<Int, Int>> {
        mem?.let { return it }
        val m = HashMap<Int, Pair<Int, Int>>()
        p.uiStr("scroll")?.split(";")?.forEach { e ->
            val a = e.split(",").mapNotNull { it.toIntOrNull() }
            if (a.size == 3) m[a[0]] = a[1] to a[2]
        }
        mem = m
        return m
    }
    fun save(p: com.mymovieapp.app.data.Prefs, m: Map<Int, Pair<Int, Int>>) {
        p.setUiStr("scroll", m.entries.joinToString(";") { "${it.key},${it.value.first},${it.value.second}" })
    }
}

/** Soft blur of a picture (Android 12+; older TVs just show it sharp and dark). */
private fun Modifier.softBlur(dp: Int): Modifier = this.blur(dp.dp)
