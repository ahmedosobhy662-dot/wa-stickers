package app.mulsaqati

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import java.io.File

private val Green = Color(0xFF128C7E)
private val LightGreen = Color(0xFF25D366)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Green, secondary = LightGreen,
                    primaryContainer = Color(0xFFD7F8E3), onPrimaryContainer = Color(0xFF07332D),
                ),
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    AppScreen(vm)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(vm: MainViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var nameDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Pack?>(null) }
    var videoTarget by remember { mutableStateOf<CatVideo?>(null) }
    var aboutOpen by remember { mutableStateOf(false) }

    val addLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val err = r.data?.getStringExtra("validation_error")
        vm.onAddResult(r.resultCode == Activity.RESULT_OK, err)
    }

    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            when (e) {
                is UiEvent.Toast -> Toast.makeText(ctx, e.text, Toast.LENGTH_LONG).show()
                is UiEvent.AddPack -> try {
                    addLauncher.launch(WhatsApp.addPackIntent(ctx, e.pack))
                } catch (x: ActivityNotFoundException) {
                    Toast.makeText(ctx, "واتساب مش متثبت أو نسخته قديمة", Toast.LENGTH_LONG).show()
                }
                is UiEvent.Launch -> try {
                    ctx.startActivity(e.intent)
                } catch (x: ActivityNotFoundException) {
                    Toast.makeText(ctx, "مفيش تطبيق يفتح ده", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPacks() }
    BackHandler(enabled = s.selected.isNotEmpty() || s.editing != null) { vm.clearSelection() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (s.editing != null) "تعديل: ${s.editing!!.name}" else "ملصقاتي",
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (s.editing != null || s.selected.isNotEmpty())
                        IconButton(onClick = vm::clearSelection) { Icon(Icons.Default.Close, "إلغاء") }
                },
                actions = {
                    IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, "تحديث") }
                    IconButton(onClick = { aboutOpen = true }) { Icon(Icons.Default.Info, "عن التطبيق") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Green, titleContentColor = Color.White,
                    actionIconContentColor = Color.White, navigationIconContentColor = Color.White,
                ),
            )
        },
        bottomBar = {
            Column {
                if (s.selected.isNotEmpty() || s.editing != null) {
                    SelectionBar(s, onSave = {
                        val err = vm.validate()
                        if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show() else nameDialog = true
                    })
                }
                NavigationBar {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Default.EmojiEmotions, null) }, label = { Text("كل الملصقات") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 },
                        icon = {
                            BadgedBox(badge = { if (s.packs.isNotEmpty()) Badge { Text("${s.packs.size}") } }) {
                                Icon(Icons.Default.Collections, null)
                            }
                        },
                        label = { Text("باقاتي") })
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (s.updateUrl != null) {
                Surface(color = Color(0xFFFFF3C4), modifier = Modifier.fillMaxWidth().clickable {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.updateUrl)))
                }) {
                    Text("فيه نسخة جديدة من التطبيق، دوس هنا علشان تنزلها", Modifier.padding(12.dp))
                }
            }
            if (s.whatsappMissing) {
                Surface(color = Color(0xFFFFE0E0), modifier = Modifier.fillMaxWidth()) {
                    Text("واتساب مش متثبت على الموبايل ده، الإضافة مش هتشتغل", Modifier.padding(12.dp))
                }
            }
            if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (tab) {
                0 -> LibraryTab(s, vm::toggle, onVideo = { videoTarget = it }, onRetry = vm::refresh,
                    onAddCategory = { c ->
                        vm.selectCategory(c)
                        val err = vm.validate()
                        if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show() else nameDialog = true
                    })
                else -> PacksTab(s,
                    onAdd = vm::addToWhatsApp,
                    onEdit = { vm.startEdit(it); tab = 0 },
                    onDelete = { deleteTarget = it },
                    onBrowse = { tab = 0 })
            }
        }
    }

    if (nameDialog) {
        var name by remember { mutableStateOf(vm.defaultName()) }
        AlertDialog(
            onDismissRequest = { nameDialog = false },
            title = { Text(if (s.editing != null) "حفظ التعديلات" else "اسم الباقة") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, singleLine = true,
                        label = { Text("الاسم اللي هيظهر في واتساب") })
                    val cat = s.catalog
                    if (s.editing == null && cat != null) {
                        val sel = s.selected.mapNotNull { cat.sticker(it) }
                        val a = sel.count { it.animated }
                        val st = sel.size - a
                        if (a > 0 && st > 0) {
                            Spacer(Modifier.height(8.dp))
                            Text("واتساب بيفصل الملصقات المتحركة عن الثابتة، فهنعمل باقتين.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = { nameDialog = false; vm.save(name.trim()) }) {
                    Text(if (s.editing != null) "حفظ" else "أضف لواتساب")
                }
            },
            dismissButton = { TextButton(onClick = { nameDialog = false }) { Text("إلغاء") } },
        )
    }

    deleteTarget?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("حذف \"${p.name}\"؟") },
            text = { Text("الباقة هتتشال من التطبيق ومن واتساب.") },
            confirmButton = {
                Button(onClick = { vm.deletePack(p); deleteTarget = null },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828))) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("إلغاء") } },
        )
    }

    videoTarget?.let { v ->
        AlertDialog(
            onDismissRequest = { videoTarget = null },
            title = { Text(v.title.ifBlank { "فيديو" }) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(model = v.thumb, contentDescription = null,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit)
                    Spacer(Modifier.height(8.dp))
                    Text("علشان تعمل منه ملصق بصوت: احفظه في المعرض، وبعدين في واتساب افتح الملصقات ← إنشاء ملصق ← " +
                        "اختار الفيديو ← زرار الصوت ← الصوت الأصلي. (واتساب لسه مبيسمحش للتطبيقات تضيف ملصقات بصوت بنفسها.)",
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.shareVideo(v); videoTarget = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("ابعته كفيديو عادي")
                    }
                }
            },
            confirmButton = {
                Button(onClick = { vm.saveVideoToGallery(v); videoTarget = null }) { Text("احفظ في المعرض") }
            },
            dismissButton = { TextButton(onClick = { videoTarget = null }) { Text("إغلاق") } },
        )
    }

    if (aboutOpen) {
        AlertDialog(
            onDismissRequest = { aboutOpen = false },
            title = { Text("عن التطبيق") },
            text = {
                Text("ملصقاتي — نسخة ${BuildConfig.VERSION_NAME}\n\n" +
                    "الباقات الجاهزة من إيموجي Noto من Google، مرخصة بـ CC BY 4.0.\n" +
                    "https://googlefonts.github.io/noto-emoji-animation/")
            },
            confirmButton = { TextButton(onClick = { aboutOpen = false }) { Text("تمام") } },
        )
    }

    s.busy?.let { msg ->
        AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Spacer(Modifier.width(16.dp))
                Text(msg)
            }
        })
    }
}

@Composable
private fun SelectionBar(s: UiState, onSave: () -> Unit) {
    val cat = s.catalog
    val sel = s.selected.mapNotNull { cat?.sticker(it) }
    val a = sel.count { it.animated }
    Surface(color = MaterialTheme.colorScheme.primaryContainer, tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("اخترت ${sel.size}", fontWeight = FontWeight.Bold)
                Text("ثابت ${sel.size - a} • متحرك $a", style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onSave) {
                Icon(if (s.editing != null) Icons.Default.Save else Icons.Default.AddCircle, null)
                Spacer(Modifier.width(6.dp))
                Text(if (s.editing != null) "حفظ التعديلات" else "أضف لواتساب")
            }
        }
    }
}

@Composable
private fun LibraryTab(
    s: UiState,
    onToggle: (String) -> Unit,
    onVideo: (CatVideo) -> Unit,
    onRetry: () -> Unit,
    onAddCategory: (Category) -> Unit,
) {
    val cat = s.catalog
    if (cat == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (s.error != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.error, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
                Button(onClick = onRetry) { Text("حاول تاني") }
            } else CircularProgressIndicator()
        }
        return
    }
    if (cat.categories.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("لسه مفيش ملصقات. أول ما تتضاف هتظهر هنا.", textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
        }
        return
    }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableIntStateOf(0) } // 0 الكل، 1 ثابت، 2 متحرك
    val cats = cat.categories.filter { filter == null || it.id == filter }

    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("الكل") })
            cat.categories.forEach { c ->
                FilterChip(selected = filter == c.id, onClick = { filter = c.id }, label = { Text(c.name) })
            }
        }
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("كل الأنواع", "ثابتة", "متحركة").forEachIndexed { i, t ->
                AssistChip(onClick = { kind = i }, label = { Text(t) },
                    colors = if (kind == i) AssistChipDefaults.assistChipColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer) else AssistChipDefaults.assistChipColors())
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(96.dp),
            contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            cats.forEach { c ->
                val stickers = c.stickers.filter { kind == 0 || (kind == 2) == it.animated }
                if (stickers.isEmpty() && (kind != 0 || c.videos.isEmpty())) return@forEach
                item(key = "h_${c.id}", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("${c.stickers.size} ملصق", style = MaterialTheme.typography.bodySmall)
                        }
                        if (c.stickers.size >= PackStore.MIN) {
                            FilledTonalButton(onClick = { onAddCategory(c) }) {
                                Icon(Icons.Default.AddCircle, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("أضف الباقة كلها")
                            }
                        }
                    }
                }
                if (kind == 0 && c.videos.isNotEmpty()) {
                    item(key = "v_${c.id}", span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(c.videos, key = { it.id }) { v -> VideoCard(v) { onVideo(v) } }
                        }
                    }
                }
                items(stickers, key = { "${c.id}_${it.id}" }) { st ->
                    StickerCell(st, selectedIndex = s.selected.indexOf(st.id), onClick = { onToggle(st.id) })
                }
            }
        }
    }
}

@Composable
private fun StickerCell(st: CatSticker, selectedIndex: Int, onClick: () -> Unit) {
    val selected = selectedIndex >= 0
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color(0xFFF2F2F2))
            .border(if (selected) 3.dp else 0.dp, if (selected) Green else Color.Transparent, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        AsyncImage(model = st.url, contentDescription = st.title,
            modifier = Modifier.fillMaxSize().padding(6.dp), contentScale = ContentScale.Fit)
        if (st.animated) {
            Icon(Icons.Default.PlayCircle, "متحرك", tint = Color(0x99000000),
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(18.dp))
        }
        if (selected) {
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(CircleShape).background(Green),
                contentAlignment = Alignment.Center) {
                Text("${selectedIndex + 1}", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun VideoCard(v: CatVideo, onClick: () -> Unit) {
    Box(Modifier.width(150.dp).height(100.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)
        .clickable(onClick = onClick)) {
        AsyncImage(model = v.thumb, contentDescription = v.title, modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop)
        Icon(Icons.Default.VolumeUp, null, tint = Color.White,
            modifier = Modifier.align(Alignment.Center).size(36.dp).background(Color(0x66000000), CircleShape).padding(6.dp))
        if (v.title.isNotBlank()) Text(v.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x88000000)).padding(4.dp))
    }
}

@Composable
private fun PacksTab(
    s: UiState,
    onAdd: (Pack) -> Unit,
    onEdit: (Pack) -> Unit,
    onDelete: (Pack) -> Unit,
    onBrowse: () -> Unit,
) {
    val ctx = LocalContext.current
    if (s.packs.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("لسه معملتش باقات.\nاختار الملصقات اللي عاجباك من \"كل الملصقات\" ودوس \"أضف لواتساب\".",
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onBrowse) { Text("اختار ملصقات") }
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(s.packs, key = { it.pack.id }) { ui ->
            val p = ui.pack
            val dir = PackStore.dir(ctx, p.id)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = File(dir, PackStore.TRAY), contentDescription = null, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Bold)
                            Text("${p.stickers.size} ملصق • ${if (p.animated) "متحركة" else "ثابتة"}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (ui.added) AssistChip(onClick = {}, label = { Text("في واتساب ✓") })
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        p.stickers.take(6).forEach { st ->
                            AsyncImage(model = File(dir, st.file), contentDescription = null, modifier = Modifier.size(44.dp))
                        }
                        if (p.stickers.size > 6) Text("+${p.stickers.size - 6}", Modifier.align(Alignment.CenterVertically))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!ui.added) Button(onClick = { onAdd(p) }) { Text("أضف لواتساب") }
                        OutlinedButton(onClick = { onEdit(p) }) { Text("تعديل") }
                        TextButton(onClick = { onDelete(p) }) { Text("حذف", color = Color(0xFFC62828)) }
                    }
                }
            }
        }
    }
}
