package app.mulsaqati

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object WhatsApp {
    const val CONSUMER = "com.whatsapp"
    const val BUSINESS = "com.whatsapp.w4b"

    fun installed(ctx: Context, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun anyInstalled(ctx: Context) = installed(ctx, CONSUMER) || installed(ctx, BUSINESS)

    private fun whitelisted(ctx: Context, pkg: String, packId: String): Boolean {
        if (!installed(ctx, pkg)) return false
        val uri = Uri.Builder().scheme("content")
            .authority("$pkg.provider.sticker_whitelist_check")
            .appendPath("is_whitelisted")
            .appendQueryParameter("authority", StickerContentProvider.AUTHORITY)
            .appendQueryParameter("identifier", packId)
            .build()
        return try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow("result")) == 1
            } ?: false
        } catch (e: Exception) {
            false
        }
    }

    /** هل الباقة مضافة بالفعل في كل نسخ واتساب المثبتة؟ */
    fun isAdded(ctx: Context, packId: String): Boolean {
        val pkgs = listOf(CONSUMER, BUSINESS).filter { installed(ctx, it) }
        return pkgs.isNotEmpty() && pkgs.all { whitelisted(ctx, it, packId) }
    }

    fun addPackIntent(ctx: Context, pack: Pack): Intent {
        val intent = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK")
            .putExtra("sticker_pack_id", pack.id)
            .putExtra("sticker_pack_authority", StickerContentProvider.AUTHORITY)
            .putExtra("sticker_pack_name", pack.name)
        val c = installed(ctx, CONSUMER) && !whitelisted(ctx, CONSUMER, pack.id)
        val b = installed(ctx, BUSINESS) && !whitelisted(ctx, BUSINESS, pack.id)
        when {
            c && !b -> intent.setPackage(CONSUMER)
            b && !c -> intent.setPackage(BUSINESS)
            // لو الاتنين مثبتين، أندرويد هيسأل المستخدم يختار
        }
        return intent
    }

    /** مشاركة فيديو بالصوت في واتساب كفيديو عادي (أو حالة). */
    fun shareVideoIntent(ctx: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("video/mp4")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val c = installed(ctx, CONSUMER)
        val b = installed(ctx, BUSINESS)
        return when {
            c && !b -> send.setPackage(CONSUMER)
            b && !c -> send.setPackage(BUSINESS)
            else -> Intent.createChooser(send, "مشاركة الفيديو")
        }
    }
}
