package app.mulsaqati

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * واتساب يستعلم من هذا المزوّد عن الباقات وملصقاتها.
 * الأعمدة والمسارات مطابقة لعينة واتساب الرسمية (WhatsApp/stickers على GitHub).
 */
class StickerContentProvider : ContentProvider() {

    companion object {
        val AUTHORITY: String = BuildConfig.CONTENT_PROVIDER_AUTHORITY
        private const val METADATA = "metadata"
        private const val STICKERS = "stickers"
        private const val STICKERS_ASSET = "stickers_asset"

        private const val CODE_ALL = 1
        private const val CODE_ONE = 2
        private const val CODE_STICKERS = 3
        private const val CODE_ASSET = 4

        private val matcher = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, METADATA, CODE_ALL)
            addURI(AUTHORITY, "$METADATA/*", CODE_ONE)
            addURI(AUTHORITY, "$STICKERS/*", CODE_STICKERS)
            addURI(AUTHORITY, "$STICKERS_ASSET/*/*", CODE_ASSET)
        }

        private val PACK_COLUMNS = arrayOf(
            "sticker_pack_identifier",
            "sticker_pack_name",
            "sticker_pack_publisher",
            "sticker_pack_icon",
            "android_play_store_link",
            "ios_app_download_link",
            "sticker_pack_publisher_email",
            "sticker_pack_publisher_website",
            "sticker_pack_privacy_policy_website",
            "sticker_pack_license_agreement_website",
            "image_data_version",
            "whatsapp_will_not_cache_stickers",
            "animated_sticker_pack",
        )
        private val STICKER_COLUMNS = arrayOf(
            "sticker_file_name",
            "sticker_emoji",
            "sticker_accessibility_text",
        )
    }

    override fun onCreate(): Boolean = true

    private fun ctx() = context ?: throw IllegalStateException("no context")

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): Cursor {
        val cursor = when (matcher.match(uri)) {
            CODE_ALL -> packsCursor(PackStore.list(ctx()))
            CODE_ONE -> packsCursor(listOfNotNull(PackStore.get(ctx(), uri.lastPathSegment ?: "")))
            CODE_STICKERS -> stickersCursor(PackStore.get(ctx(), uri.lastPathSegment ?: ""))
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
        cursor.setNotificationUri(ctx().contentResolver, uri)
        return cursor
    }

    private fun packsCursor(packs: List<Pack>): Cursor {
        val c = MatrixCursor(PACK_COLUMNS)
        val publisher = ctx().getString(R.string.app_name)
        val site = if (BuildConfig.GITHUB_REPO.isNotEmpty()) "https://github.com/${BuildConfig.GITHUB_REPO}" else ""
        packs.filter { it.stickers.size >= PackStore.MIN }.forEach { p ->
            c.addRow(arrayOf<Any>(
                p.id, p.name, publisher, PackStore.TRAY,
                "", "", "", site, "", "",
                p.version.toString(), 0, if (p.animated) 1 else 0,
            ))
        }
        return c
    }

    private fun stickersCursor(pack: Pack?): Cursor {
        val c = MatrixCursor(STICKER_COLUMNS)
        pack?.stickers?.forEach { s ->
            c.addRow(arrayOf<Any>(s.file, s.emojis.joinToString(","), s.emojis.joinToString(" ")))
        }
        return c
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        if (matcher.match(uri) != CODE_ASSET) throw FileNotFoundException(uri.toString())
        val seg = uri.pathSegments
        if (seg.size != 3) throw FileNotFoundException(uri.toString())
        val packId = seg[1]
        val name = seg[2]
        if (name.contains('/') || name.contains("..") || packId.contains("..")) throw FileNotFoundException(name)
        val f = File(PackStore.dir(ctx(), packId), name)
        if (!f.exists()) throw FileNotFoundException(f.path)
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0, f.length())
    }

    override fun getType(uri: Uri): String = when (matcher.match(uri)) {
        CODE_ALL -> "vnd.android.cursor.dir/vnd.$AUTHORITY.$METADATA"
        CODE_ONE -> "vnd.android.cursor.item/vnd.$AUTHORITY.$METADATA"
        CODE_STICKERS -> "vnd.android.cursor.dir/vnd.$AUTHORITY.$STICKERS"
        CODE_ASSET -> if (uri.lastPathSegment == PackStore.TRAY) "image/png" else "image/webp"
        else -> throw IllegalArgumentException("Unknown URI: $uri")
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
