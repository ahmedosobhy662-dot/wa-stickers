package app.mulsaqati

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class PackUi(val pack: Pack, val added: Boolean)

data class UiState(
    val catalog: Catalog? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val packs: List<PackUi> = emptyList(),
    val selected: List<String> = emptyList(),
    val editing: Pack? = null,
    val busy: String? = null,
    val updateUrl: String? = null,
    val whatsappMissing: Boolean = false,
    val suggestedName: String? = null,
)

sealed interface UiEvent {
    data class AddPack(val pack: Pack) : UiEvent
    data class Launch(val intent: Intent) : UiEvent
    data class Toast(val text: String) : UiEvent
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()

    val state = MutableStateFlow(UiState(catalog = CatalogRepo.cached(app)))
    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val addQueue = ArrayDeque<Pack>()

    init {
        refresh()
        refreshPacks()
        checkAppUpdate()
    }

    private fun toast(t: String) { _events.trySend(UiEvent.Toast(t)) }

    fun refresh() {
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val c = CatalogRepo.fetch(ctx)
                state.update { it.copy(catalog = c, loading = false) }
            } catch (e: Exception) {
                state.update {
                    it.copy(loading = false,
                        error = if (it.catalog == null) "مفيش إنترنت أو حصلت مشكلة في تحميل الملصقات" else null)
                }
                if (state.value.catalog != null) toast("مقدرتش أحدّث الملصقات، بعرض آخر نسخة محفوظة")
            }
        }
    }

    fun refreshPacks() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                PackStore.list(ctx).map { PackUi(it, WhatsApp.isAdded(ctx, it.id)) }
            }
            state.update { it.copy(packs = list, whatsappMissing = !WhatsApp.anyInstalled(ctx)) }
        }
    }

    fun toggle(id: String) = state.update {
        val sel = if (id in it.selected) it.selected - id else {
            if (it.selected.size >= 90) { toast("كفاية كده 😄 الحد الأقصى 90 ملصق مرة واحدة"); it.selected } else it.selected + id
        }
        it.copy(selected = sel)
    }

    fun clearSelection() = state.update { it.copy(selected = emptyList(), editing = null, suggestedName = null) }

    /** يختار كل ملصقات القسم مرة واحدة علشان تتضاف كباقة جاهزة. */
    fun selectCategory(c: Category) = state.update {
        it.copy(editing = null, selected = c.stickers.map { s -> s.id }, suggestedName = c.name)
    }

    fun startEdit(pack: Pack) = state.update {
        it.copy(editing = pack, selected = pack.stickers.map { s -> s.sourceId })
    }

    fun deletePack(pack: Pack) {
        viewModelScope.launch(Dispatchers.IO) {
            PackStore.delete(ctx, pack.id)
            ctx.contentResolver.notifyChange(
                android.net.Uri.parse("content://${StickerContentProvider.AUTHORITY}/metadata"), null)
            refreshPacks()
            toast("اتحذفت الباقة \"${pack.name}\"")
        }
    }

    /** يرجع رسالة خطأ لو الاختيار مش صالح، أو null لو تمام. */
    fun validate(): String? {
        val s = state.value
        val cat = s.catalog ?: return "الملصقات لسه بتحمل"
        val stickers = s.selected.mapNotNull { cat.sticker(it) }
        val editing = s.editing
        if (editing != null) {
            val same = stickers.filter { it.animated == editing.animated }
            if (same.size != stickers.size)
                return if (editing.animated) "الباقة دي متحركة، اختار ملصقات متحركة بس" else "الباقة دي ثابتة، اختار ملصقات ثابتة بس"
            if (same.size < PackStore.MIN) return "الباقة لازم يبقى فيها 3 ملصقات على الأقل"
            if (same.size > PackStore.MAX) return "الباقة الواحدة فيها 30 ملصق كحد أقصى"
            return null
        }
        val (anim, still) = stickers.partition { it.animated }
        if (still.size in 1 until PackStore.MIN)
            return "اخترت ${still.size} ملصق ثابت. واتساب محتاج 3 على الأقل في الباقة (والملصقات الثابتة والمتحركة بيتحطوا في باقات منفصلة)"
        if (anim.size in 1 until PackStore.MIN)
            return "اخترت ${anim.size} ملصق متحرك. واتساب محتاج 3 على الأقل في الباقة (والملصقات الثابتة والمتحركة بيتحطوا في باقات منفصلة)"
        if (stickers.isEmpty()) return "اختار ملصقات الأول"
        return null
    }

    fun defaultName(): String = state.value.editing?.name ?: state.value.suggestedName
        ?: "ملصقاتي ${state.value.packs.size + 1}"

    /** يحفظ الاختيار كباقة (أو أكتر) ويبدأ إضافتها لواتساب. */
    fun save(name: String) {
        val s = state.value
        val cat = s.catalog ?: return
        val stickers = s.selected.mapNotNull { cat.sticker(it) }
        val editing = s.editing
        state.update { it.copy(busy = "بنزّل الملصقات ونجهز الباقة…") }
        viewModelScope.launch {
            try {
                val saved = mutableListOf<Pack>()
                if (editing != null) {
                    saved += PackStore.save(ctx, editing, name, stickers)
                } else {
                    val groups = stickers.partition { !it.animated }.toList().filter { it.isNotEmpty() }
                    val chunks = groups.flatMap { g ->
                        val n = (g.size + PackStore.MAX - 1) / PackStore.MAX
                        val per = (g.size + n - 1) / n
                        g.chunked(per)
                    }
                    chunks.forEachIndexed { i, chunk ->
                        val label = when {
                            chunks.size == 1 -> name
                            else -> "$name ${i + 1}"
                        }
                        saved += PackStore.save(ctx, null, label, chunk)
                    }
                }
                ctx.contentResolver.notifyChange(
                    android.net.Uri.parse("content://${StickerContentProvider.AUTHORITY}/metadata"), null)
                state.update { it.copy(busy = null, selected = emptyList(), editing = null, suggestedName = null) }
                refreshPacks()
                if (editing != null && WhatsApp.isAdded(ctx, editing.id)) {
                    toast("اتحدثت الباقة ✓ التعديلات هتظهر في واتساب خلال شوية")
                } else {
                    addQueue.clear(); addQueue.addAll(saved)
                    nextAdd()
                }
            } catch (e: Exception) {
                state.update { it.copy(busy = null) }
                toast("حصلت مشكلة في تنزيل الملصقات، اتأكد من الإنترنت وجرّب تاني")
            }
        }
    }

    fun addToWhatsApp(pack: Pack) {
        addQueue.clear(); addQueue.add(pack); nextAdd()
    }

    private fun nextAdd() {
        if (!WhatsApp.anyInstalled(ctx)) {
            addQueue.clear(); toast("واتساب مش متثبت على الموبايل ده"); return
        }
        val p = addQueue.removeFirstOrNull() ?: return
        _events.trySend(UiEvent.AddPack(p))
    }

    fun onAddResult(ok: Boolean, validationError: String?) {
        if (validationError != null) toast("واتساب رفض الباقة: $validationError")
        else if (ok) toast("اتضافت لواتساب ✓")
        refreshPacks()
        nextAdd()
    }

    fun shareVideo(v: CatVideo) {
        state.update { it.copy(busy = "بنزّل الفيديو…") }
        viewModelScope.launch {
            try {
                val f = downloadVideo(v)
                state.update { it.copy(busy = null) }
                _events.trySend(UiEvent.Launch(WhatsApp.shareVideoIntent(ctx, f)))
            } catch (e: Exception) {
                state.update { it.copy(busy = null) }
                toast("مقدرتش أنزّل الفيديو")
            }
        }
    }

    private suspend fun downloadVideo(v: CatVideo): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "videos").apply { mkdirs() }
        File(dir, "${v.id}.mp4").also { if (!it.exists()) Net.download(v.url, it) }
    }

    /** يحفظ الفيديو في المعرض علشان المستخدم يعمل منه ملصق بصوت من جوه واتساب. */
    fun saveVideoToGallery(v: CatVideo) {
        state.update { it.copy(busy = "بنحفظ الفيديو في المعرض…") }
        viewModelScope.launch {
            try {
                val f = downloadVideo(v)
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    withContext(Dispatchers.IO) {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, "mulsaqati_${v.id}.mp4")
                            put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                            put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/Mulsaqati")
                        }
                        val resolver = ctx.contentResolver
                        val uri = resolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw java.io.IOException("insert failed")
                        resolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                    }
                    state.update { it.copy(busy = null) }
                    toast("اتحفظ في المعرض ✓ افتح واتساب ← الملصقات ← إنشاء ملصق ← اختار الفيديو ← زرار الصوت ← الصوت الأصلي")
                } else {
                    state.update { it.copy(busy = null) }
                    _events.trySend(UiEvent.Launch(WhatsApp.shareVideoIntent(ctx, f)))
                }
            } catch (e: Exception) {
                state.update { it.copy(busy = null) }
                toast("مقدرتش أحفظ الفيديو")
            }
        }
    }

    private fun checkAppUpdate() {
        val repo = BuildConfig.GITHUB_REPO
        if (repo.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = JSONObject(String(Net.get("https://api.github.com/repos/$repo/releases/latest")))
                val latest = json.optString("tag_name").removePrefix("v").toIntOrNull() ?: return@launch
                if (latest > BuildConfig.VERSION_CODE) {
                    state.update { it.copy(updateUrl = "https://github.com/$repo/releases/latest/download/mulsaqati.apk") }
                }
            } catch (_: Exception) {
            }
        }
    }
}
