package com.senzaproject.senzatools.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.senzaproject.senzatools.domain.model.DiagnosticReport

/** Preferensi tampilan (0 = ikuti sistem, 1 = terang, 2 = gelap). */
class UiPrefs(ctx: Context) {
    private val app = ctx.applicationContext
    private val prefs = ctx.getSharedPreferences("senza_ui", Context.MODE_PRIVATE)

    var themeMode by mutableStateOf(prefs.getInt("theme", 0))
        private set
    var reducedEffects by mutableStateOf(prefs.getBoolean("reduced", false))
        private set

    /** Gaya tampilan (Custom UI): 0 Default, 1 Liquid Glass, 2 Soft Liquid Glass, 3 Cyber. */
    var uiStyle by mutableStateOf(prefs.getInt("style", 0))
        private set

    @JvmName("applyUiStyle")
    fun setUiStyle(v: Int) {
        uiStyle = v
        prefs.edit().putInt("style", v).apply()
    }

    /** Geser kiri/kanan untuk pindah antar menu utama. */
    var swipeNav by mutableStateOf(prefs.getBoolean("swipe", true))
        private set

    /** Naik tiap wallpaper diganti/dihapus, supaya tampilan memuat ulang gambarnya. */
    var wallpaperVersion by mutableStateOf(prefs.getInt("wp_ver", 0))
        private set

    /** Kegelapan/keputihan lapisan di atas wallpaper (0..80) supaya teks tetap terbaca. */
    var wallpaperDim by mutableStateOf(prefs.getInt("wp_dim", 30))
        private set

    val wallpaperFile: File get() = File(app.filesDir, "wallpaper.jpg")
    val hasWallpaper: Boolean get() = wallpaperVersion > 0 && wallpaperFile.exists()

    @JvmName("applySwipeNav")
    fun setSwipeNav(v: Boolean) {
        swipeNav = v
        prefs.edit().putBoolean("swipe", v).apply()
    }

    @JvmName("applyWallpaperDim")
    fun setWallpaperDim(v: Int) {
        wallpaperDim = v.coerceIn(0, 80)
        prefs.edit().putInt("wp_dim", wallpaperDim).apply()
    }

    /** Baca gambar dari [uri], diperkecil (sisi terpanjang <= 2048) dan rotasi EXIF diterapkan. */
    private fun decodeForWallpaper(uri: Uri): Bitmap? {
        val cr = app.contentResolver
        // CATATAN: dengan inJustDecodeBounds=true, decodeStream SELALU mengembalikan null (hanya mengisi opts).
        // Versi sebelumnya memakai hasil itu sebagai tanda gagal sehingga semua gambar dianggap tidak terbaca.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var bmp: Bitmap? = null
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            bmp = try {
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) {
                val orientation = try {
                    cr.openInputStream(uri)?.use {
                        android.media.ExifInterface(it).getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL
                        )
                    } ?: android.media.ExifInterface.ORIENTATION_NORMAL
                } catch (_: Throwable) {
                    android.media.ExifInterface.ORIENTATION_NORMAL
                }
                val m = Matrix()
                when (orientation) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                    else -> {}
                }
                if (!m.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
        }
        // Cadangan (HEIC/AVIF dan format lain yang tidak dikenali BitmapFactory) lewat ImageDecoder, Android 9+.
        if (bmp == null && android.os.Build.VERSION.SDK_INT >= 28) {
            bmp = try {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(cr, uri)) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > 2048) {
                        val f = 2048f / longest
                        decoder.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
                    }
                }
            } catch (_: Throwable) {
                null
            }
        }
        return bmp
    }

    /** Salin gambar pilihan galeri ke penyimpanan app (diperkecil, rotasi EXIF diterapkan). */
    suspend fun setWallpaper(uri: Uri): Boolean {
        val ok = withContext(Dispatchers.IO) {
            try {
                val bmp = decodeForWallpaper(uri) ?: return@withContext false
                val tmp = File(app.filesDir, "wallpaper.tmp")
                val written = tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                if (!written) return@withContext false
                val dst = wallpaperFile
                if (dst.exists()) dst.delete()
                tmp.renameTo(dst) && dst.length() > 0
            } catch (_: Throwable) {
                false
            }
        }
        if (ok) bumpWallpaper()
        return ok
    }

    fun clearWallpaper() {
        wallpaperFile.delete()
        wallpaperVersion = 0
        prefs.edit().putInt("wp_ver", 0).apply()
    }

    private fun bumpWallpaper() {
        wallpaperVersion = prefs.getInt("wp_ver", 0) + 1
        prefs.edit().putInt("wp_ver", wallpaperVersion).apply()
    }

    @JvmName("applyThemeMode")
    fun setThemeMode(v: Int) {
        themeMode = v
        prefs.edit().putInt("theme", v).apply()
    }

    @JvmName("applyReducedEffects")
    fun setReducedEffects(v: Boolean) {
        reducedEffects = v
        prefs.edit().putBoolean("reduced", v).apply()
    }
}

/** Ringkasan analisis terakhir yang dapat (atas pilihan pengguna) dilampirkan ke layar lain. */
class SessionContext {
    var lastPropSummary by mutableStateOf<String?>(null)
    var lastApkSummary by mutableStateOf<String?>(null)
    var lastRomSummary by mutableStateOf<String?>(null)
    var lastLog by mutableStateOf<String?>(null)
    var lastDiagnostic by mutableStateOf<DiagnosticReport?>(null)
}
