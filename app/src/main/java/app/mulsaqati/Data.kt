package app.mulsaqati

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// ---------- الكتالوج القادم من الإنترنت ----------

data class CatSticker(
    val id: String,
    val url: String,
    val animated: Boolean,
    val emojis: List<String>,
    val title: String,
)

data class CatVideo(val id: String, val url: String, val thumb: String, val title: String)

data class Category(
    val id: String,
    val name: String,
    val stickers: List<CatSticker>,
    val videos: List<CatVideo>,
)

data class Catalog(val version: Int, val categories: List<Category>) {
    val allStickers: List<CatSticker> get() = categories.flatMap { it.stickers }
    fun sticker(id: String): CatSticker? = allStickers.firstOrNull { it.id == id }
}

object Net {
    fun get(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    fun download(url: String, dst: File) {
        val tmp = File(dst.parentFile, dst.name + ".part")
        tmp.writeBytes(get(url))
        if (!tmp.renameTo(dst)) {
            dst.delete(); tmp.renameTo(dst)
        }
    }
}

object CatalogRepo {
    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "catalog.json")

    fun parse(json: String, catalogUrl: String): Catalog {
        val base = catalogUrl.substringBeforeLast('/') + "/"
        fun abs(u: String) = if (u.startsWith("http")) u else base + u
        val root = JSONObject(json)
        val cats = root.optJSONArray("categories") ?: JSONArray()
        val list = (0 until cats.length()).map { i ->
            val c = cats.getJSONObject(i)
            val st = c.optJSONArray("stickers") ?: JSONArray()
            val vd = c.optJSONArray("videos") ?: JSONArray()
            Category(
                id = c.getString("id"),
                name = c.getString("name"),
                stickers = (0 until st.length()).map { j ->
                    val s = st.getJSONObject(j)
                    val em = s.optJSONArray("emojis") ?: JSONArray()
                    CatSticker(
                        id = s.getString("id"),
                        url = abs(s.getString("url")),
                        animated = s.optBoolean("animated"),
                        emojis = (0 until em.length()).map { em.getString(it) },
                        title = s.optString("title"),
                    )
                },
                videos = (0 until vd.length()).map { j ->
                    val v = vd.getJSONObject(j)
                    CatVideo(v.getString("id"), abs(v.getString("url")), abs(v.getString("thumb")), v.optString("title"))
                },
            )
        }
        return Catalog(root.optInt("version"), list)
    }

    fun cached(ctx: Context): Catalog? = try {
        cacheFile(ctx).takeIf { it.exists() }?.let { parse(it.readText(), BuildConfig.CATALOG_URL) }
    } catch (e: Exception) {
        null
    }

    suspend fun fetch(ctx: Context): Catalog = withContext(Dispatchers.IO) {
        val url = BuildConfig.CATALOG_URL
        val text = String(Net.get("$url?t=${System.currentTimeMillis() / 60000}"), Charsets.UTF_8)
        val catalog = parse(text, url)
        cacheFile(ctx).writeText(text)
        catalog
    }
}

// ---------- الباقات التي يصنعها المستخدم على موبايله ----------

data class PackSticker(val sourceId: String, val file: String, val emojis: List<String>)

data class Pack(
    val id: String,
    val name: String,
    val animated: Boolean,
    val version: Int,
    val stickers: List<PackSticker>,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("animated", animated).put("version", version)
        .put("stickers", JSONArray().apply {
            stickers.forEach {
                put(JSONObject().put("sourceId", it.sourceId).put("file", it.file)
                    .put("emojis", JSONArray(it.emojis)))
            }
        })

    companion object {
        fun fromJson(o: JSONObject): Pack {
            val arr = o.getJSONArray("stickers")
            return Pack(
                id = o.getString("id"),
                name = o.getString("name"),
                animated = o.optBoolean("animated"),
                version = o.optInt("version", 1),
                stickers = (0 until arr.length()).map { i ->
                    val s = arr.getJSONObject(i)
                    val em = s.getJSONArray("emojis")
                    PackSticker(s.getString("sourceId"), s.getString("file"),
                        (0 until em.length()).map { em.getString(it) })
                },
            )
        }
    }
}

object PackStore {
    const val TRAY = "tray.png"
    const val MIN = 3
    const val MAX = 30

    fun root(ctx: Context) = File(ctx.filesDir, "packs").apply { mkdirs() }
    fun dir(ctx: Context, id: String) = File(root(ctx), id)

    @Synchronized
    fun list(ctx: Context): List<Pack> =
        (root(ctx).listFiles() ?: emptyArray())
            .mapNotNull { d ->
                try {
                    Pack.fromJson(JSONObject(File(d, "pack.json").readText()))
                } catch (e: Exception) {
                    null
                }
            }
            .sortedBy { it.id }

    fun get(ctx: Context, id: String): Pack? = list(ctx).firstOrNull { it.id == id }

    @Synchronized
    private fun write(ctx: Context, pack: Pack) {
        val d = dir(ctx, pack.id).apply { mkdirs() }
        val tmp = File(d, "pack.json.tmp")
        tmp.writeText(pack.toJson().toString())
        tmp.renameTo(File(d, "pack.json"))
    }

    fun delete(ctx: Context, id: String) {
        dir(ctx, id).deleteRecursively()
    }

    /** ينشئ باقة جديدة أو يحدّث باقة موجودة، وينزّل الملصقات على الموبايل. */
    suspend fun save(
        ctx: Context,
        existing: Pack?,
        name: String,
        stickers: List<CatSticker>,
    ): Pack = withContext(Dispatchers.IO) {
        require(stickers.size in MIN..MAX)
        val animated = stickers.first().animated
        val id = existing?.id ?: "pack_${System.currentTimeMillis()}"
        val d = dir(ctx, id).apply { mkdirs() }
        val entries = stickers.map { s ->
            val fileName = "${s.id}.webp"
            val f = File(d, fileName)
            if (!f.exists() || f.length() == 0L) Net.download(s.url, f)
            PackSticker(s.id, fileName, s.emojis.ifEmpty { listOf("🙂") }.take(3))
        }
        // احذف الملصقات التي أزيلت من الباقة
        val keep = entries.map { it.file }.toSet() + setOf("pack.json", TRAY)
        d.listFiles()?.forEach { if (it.name !in keep) it.delete() }
        makeTray(File(d, entries.first().file), File(d, TRAY))
        val pack = Pack(id, name.take(120), animated, (existing?.version ?: 0) + 1, entries)
        write(ctx, pack)
        pack
    }

    /** أيقونة الباقة: 96x96 PNG أقل من 50KB. */
    private fun makeTray(src: File, dst: File) {
        val bmp = BitmapFactory.decodeFile(src.absolutePath)
            ?: Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val scaled = Bitmap.createScaledBitmap(bmp, 96, 96, true)
        dst.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
