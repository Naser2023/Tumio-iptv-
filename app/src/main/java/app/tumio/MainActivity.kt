package app.tumio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Violet = Color(0xFF7C3AED)
val Cyan = Color(0xFF22D3EE)
val Bg = Color(0xFF0B0814)
val Card = Color(0xFF1A1530)

class MainActivity : ComponentActivity() {
    private var pendingAddon by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingAddon = intent?.dataString
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Violet, secondary = Cyan, background = Bg, surface = Card)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { TumioApp(pendingAddon) { pendingAddon = null } }
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); pendingAddon = intent.dataString }
}

sealed class Tab(val label: String) { object Home : Tab("Home"); object Search : Tab("Search"); object List : Tab("My List"); object Profile : Tab("Profile") }

@Composable
fun TumioApp(incomingAddon: String?, consumed: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    var tab by remember { mutableStateOf<Tab>(Tab.Home) }
    var detail by remember { mutableStateOf<Meta?>(null) }
    var player by remember { mutableStateOf<Pair<Stream, String>?>(null) }
    var listVersion by remember { mutableIntStateOf(0) }
    var addonsVersion by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(incomingAddon) {
        if (incomingAddon != null) {
            runCatching { withContext(Dispatchers.IO) { Api.addUrl(incomingAddon) } }.onSuccess { a ->
                store.saveAddons(store.addons().filter { it.base != a.base } + a); addonsVersion++; tab = Tab.Profile
            }
            consumed()
        }
    }

    if (player != null) {
        BackHandler { player = null }
        val (ps, pt) = player!!
        if (ps.infoHash != null) TorrentPlayer(ps, pt) else VideoPlayer(ps.url, pt)
        return
    }
    if (detail != null) {
        BackHandler { detail = null }
        DetailScreen(detail!!, store, { detail = null }, { st, t -> player = st to t }, { listVersion++ }, { detail = null; tab = Tab.Profile })
        return
    }
    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF120E22)) {
                listOf(Tab.Home to Icons.Filled.Home, Tab.Search to Icons.Filled.Search, Tab.List to Icons.Filled.Bookmark, Tab.Profile to Icons.Filled.Person).forEach { (t, ic) ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(ic, t.label) }, label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Color.White, indicatorColor = Violet, selectedTextColor = Cyan))
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.Home -> HomeScreen(store, listVersion) { detail = it }
                Tab.Search -> SearchScreen { detail = it }
                Tab.List -> key(listVersion) { MyListScreen(store) { detail = it } }
                Tab.Profile -> ProfileScreen(store, addonsVersion) { addonsVersion++ }
            }
        }
    }
}

@Composable
fun Loading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Cyan) }

@Composable
fun HomeScreen(store: Store, listVersion: Int, open: (Meta) -> Unit) {
    var rails by remember { mutableStateOf<List<Pair<String, List<Meta>>>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        error = null
        runCatching {
            withContext(Dispatchers.IO) {
                val movies = Api.catalog("movie"); val series = Api.catalog("series")
                val out = mutableListOf("Popular Movies" to movies, "Popular Series" to series)
                for (g in listOf("Action", "Comedy", "Drama", "Sci-Fi")) {
                    runCatching { Api.catalog("movie", g) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { out += "$g Movies" to it }
                }
                runCatching { Api.freeCatalog() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { out.add(1, "Free to Watch (Public Domain)" to it) }
                out.toList()
            }
        }.onSuccess { rails = it }.onFailure { error = it.message ?: "Network error" }
    }
    val r = rails
    if (r == null) {
        if (error != null) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Could not load: $error", color = Color.White); Spacer(Modifier.height(12.dp))
            Button(onClick = { retry++ }) { Text("Retry") }
        } else Loading()
        return
    }
    val hero = r.firstOrNull()?.second?.firstOrNull()
    LazyColumn(Modifier.fillMaxSize()) {
        if (hero != null) item { Hero(hero, store, open) }
        item { Top10(r.first().second.take(10), open) }
        items(r) { (title, items) -> Rail(title, items, open) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
fun Hero(m: Meta, store: Store, open: (Meta) -> Unit) {
    var inList by remember(m.id) { mutableStateOf(store.inList(m.id)) }
    Box(Modifier.fillMaxWidth().height(420.dp)) {
        AsyncImage(m.background ?: m.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x550B0814), Bg))))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text("TUMIO", color = Cyan, fontWeight = FontWeight.Black, letterSpacing = 4.sp, fontSize = 12.sp)
            Text(m.name, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { open(m) }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
                    Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Play")
                }
                OutlinedButton(onClick = { store.toggle(m); inList = !inList }) {
                    Icon(if (inList) Icons.Filled.Check else Icons.Filled.Add, null, tint = Color.White); Spacer(Modifier.width(4.dp)); Text("My List", color = Color.White)
                }
            }
        }
    }
}

@Composable
fun FocusScale(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (pressed) 0.95f else if (focused) 1.08f else 1f, label = "s")
    Box(
        modifier.scale(s).onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(2.dp, Cyan, RoundedCornerShape(10.dp)) else Modifier)
            .clip(RoundedCornerShape(10.dp)).clickable(interactionSource = src, indication = null, onClick = onClick),
        content = content
    )
}

@Composable
fun Poster(m: Meta, open: (Meta) -> Unit) {
    FocusScale(Modifier.width(120.dp).height(180.dp).background(Card), { open(m) }) {
        AsyncImage(m.poster, m.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun Rail(title: String, items: List<Meta>, open: (Meta) -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items) { Poster(it, open) }
        }
    }
}

@Composable
fun Top10(items: List<Meta>, open: (Meta) -> Unit) {
    Column(Modifier.padding(top = 16.dp)) {
        Text("Top 10 Today", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(items) { i, m ->
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${i + 1}", color = Violet, fontSize = 90.sp, fontWeight = FontWeight.Black, modifier = Modifier.offset(x = 14.dp))
                    Poster(m, open)
                }
            }
        }
    }
}

@Composable
fun Grid(items: List<Meta>, open: (Meta) -> Unit) {
    LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items) { m -> FocusScale(Modifier.aspectRatio(2f / 3f).background(Card), { open(m) }) { AsyncImage(m.poster, m.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
    }
}

@Composable
fun SearchScreen(open: (Meta) -> Unit) {
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Meta>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun go() { if (q.isBlank()) return; busy = true; scope.launch { results = withContext(Dispatchers.IO) { Api.search(q.trim()) }; busy = false } }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(12.dp), placeholder = { Text("Search movies and series") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }),
            leadingIcon = { Icon(Icons.Filled.Search, null) })
        if (busy) Loading() else Grid(results, open)
    }
}

@Composable
fun MyListScreen(store: Store, open: (Meta) -> Unit) {
    val items = store.myList()
    Column(Modifier.fillMaxSize()) {
        Text("My List", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        if (items.isEmpty()) Text("Nothing here yet. Add titles from their page.", color = Color.Gray, modifier = Modifier.padding(16.dp)) else Grid(items, open)
    }
}

@Composable
fun ProfileScreen(store: Store, version: Int, changed: () -> Unit) {
    var input by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val addons = remember(version) { store.addons() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Violet, Cyan))), contentAlignment = Alignment.Center) {
                    Text("T", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.width(12.dp))
                Column { Text("Tumio", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold); Text("Profile", color = Color.Gray) }
            }
        }
        item { Text("Addons", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        item { Text("Paste an addon link (stremio:// or https://...manifest.json). Streams come only from addons you add. Direct links and torrent streams are both supported (torrents are streamed while downloading). Free public-domain films are built in on Home.", color = Color.Gray, fontSize = 13.sp) }
        item {
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), placeholder = { Text("Addon link") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            Button(enabled = !busy && input.isNotBlank(), onClick = {
                busy = true; msg = ""
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { Api.addUrl(input) } }
                        .onSuccess { a -> store.saveAddons(store.addons().filter { it.base != a.base } + a); msg = "Added: ${a.name}"; input = ""; changed() }
                        .onFailure { msg = "Failed: ${it.message}" }
                    busy = false
                }
            }) { Text(if (busy) "Adding..." else "Add addon") }
            if (msg.isNotEmpty()) Text(msg, color = Color.White)
        }
        items(addons) { a ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, color = Color.White, fontWeight = FontWeight.Bold)
                    Text(a.resources.joinToString(", "), color = Color.Gray, fontSize = 12.sp)
                }
                IconButton(onClick = { store.saveAddons(store.addons().filter { it.base != a.base }); changed() }) { Icon(Icons.Filled.Delete, "Remove", tint = Color.White) }
            }
        }
    }
}

@Composable
fun DetailScreen(base: Meta, store: Store, back: () -> Unit, play: (Stream, String) -> Unit, listChanged: () -> Unit, openProfile: () -> Unit) {
    val ctx = LocalContext.current
    var meta by remember { mutableStateOf(base) }
    var inList by remember { mutableStateOf(store.inList(base.id)) }
    var season by remember { mutableIntStateOf(1) }
    var result by remember { mutableStateOf<StreamResult?>(null) }
    var loadingStreams by remember { mutableStateOf(false) }
    var streamFor by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(base.id) { runCatching { withContext(Dispatchers.IO) { Api.meta(base.type, base.id) } }.getOrNull()?.let { meta = it } }

    fun findStreams(videoId: String, label: String) {
        val addons = store.addons()
        streamFor = label; loadingStreams = true; result = null
        scope.launch { result = withContext(Dispatchers.IO) { runCatching { Api.streams(addons, meta.type, videoId) }.getOrDefault(StreamResult(emptyList(), 0, 0, 1)) }; loadingStreams = false }
    }

    val seasons = meta.episodes.map { it.season }.distinct().filter { it > 0 }.sorted()
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                AsyncImage(meta.background ?: meta.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x440B0814), Bg))))
                IconButton(onClick = back, Modifier.padding(8.dp).align(Alignment.TopStart)) { Icon(Icons.Filled.ArrowBack, "Back", tint = Color.White) }
            }
        }
        item {
            Column(Modifier.padding(16.dp)) {
                Text(meta.name, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(listOf(meta.year, if (meta.rating.isNotEmpty()) "IMDb ${meta.rating}" else "", meta.genres.joinToString(", ")).filter { it.isNotEmpty() }.joinToString("  •  "), color = Color.Gray)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (meta.type == "movie") Button(onClick = { findStreams(meta.id, meta.name) }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
                        Icon(Icons.Filled.PlayArrow, null); Text("Play")
                    }
                    OutlinedButton(onClick = { store.toggle(meta); inList = !inList; listChanged() }) {
                        Icon(if (inList) Icons.Filled.Check else Icons.Filled.Add, null, tint = Color.White); Text("My List", color = Color.White)
                    }
                    meta.trailerId?.let { yt -> OutlinedButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$yt"))) }) { Text("Trailer", color = Color.White) } }
                }
                Spacer(Modifier.height(12.dp))
                Text(meta.description, color = Color(0xFFD0CCE0))
            }
        }
        if (loadingStreams || result != null) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("Sources: $streamFor", color = Cyan, fontWeight = FontWeight.Bold)
                if (loadingStreams) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Cyan)
                else {
                    val r = result
                    if (r != null && r.playable.isEmpty()) {
                        val msg = when {
                            meta.id.startsWith("ia:") -> "Could not load this film from the Internet Archive. Check your connection and try again."
                            r.addonsAsked == 0 -> "No stream addons installed. Add a Stremio stream addon (torrent or direct links)."
                            r.failed == r.addonsAsked -> "Your addons did not respond. Check the links or your connection."
                            else -> "Your addons have no source for this title. Add another addon, or watch the free films on Home."
                        }
                        Text(msg, color = Color.Gray)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = openProfile) { Text("Add addon") }
                    }
                }
            }
        }
        result?.playable?.let { list -> items(list) { s ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Card)
                .clickable { if (s.external) ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) else play(s, meta.name) }.padding(12.dp)) {
                Icon(if (s.external) Icons.Filled.Add else if (s.infoHash != null) Icons.Filled.CloudDownload else Icons.Filled.PlayArrow, null, tint = Cyan); Spacer(Modifier.width(8.dp)); Text(s.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } }
        if (meta.type == "series" && seasons.isNotEmpty()) {
            item {
                LazyRow(contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(seasons) { s -> FilterChip(selected = s == season, onClick = { season = s }, label = { Text("Season $s") }) }
                }
            }
            items(meta.episodes.filter { it.season == season }.sortedBy { it.number }) { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Card)
                    .clickable { findStreams(e.id, "S${e.season}E${e.number}") }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(e.thumb, null, Modifier.width(110.dp).height(62.dp).clip(RoundedCornerShape(6.dp)).background(Bg), contentScale = ContentScale.Crop)
                    Spacer(Modifier.width(10.dp))
                    Text("${e.number}. ${e.title}", color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.PlayArrow, "Play", tint = Cyan, modifier = Modifier.size(32.dp))
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun VideoPlayer(url: String, title: String) {
    val ctx = LocalContext.current
    val player = remember { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(url)); prepare(); playWhenReady = true } }
    DisposableEffect(Unit) { onDispose { player.release() } }
    AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = true } }, modifier = Modifier.fillMaxSize().background(Color.Black))
}

@Composable
fun TorrentPlayer(s: Stream, title: String) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Starting...") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s.infoHash) {
        runCatching { Torrents.open(ctx, s) { status = it } }
            .onSuccess { url = it }
            .onFailure { if (it !is kotlinx.coroutines.CancellationException) error = it.message ?: "Torrent failed" }
    }
    LaunchedEffect(url) { while (url != null) { status = Torrents.stats(); delay(1000) } }
    DisposableEffect(Unit) { onDispose { Torrents.stop() } }
    val u = url
    if (u == null) {
        Column(Modifier.fillMaxSize().background(Bg).padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            if (error == null) CircularProgressIndicator(color = Cyan)
            Spacer(Modifier.height(16.dp))
            Text(error ?: status, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text(title, color = Color.Gray, fontSize = 12.sp)
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        VideoPlayer(u, title)
        Text(status, color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0x88000000)).padding(4.dp))
        IconButton(onClick = {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), "video/*")) }
        }, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Icon(Icons.Filled.OpenInNew, "External player", tint = Color.White) }
    }
}
