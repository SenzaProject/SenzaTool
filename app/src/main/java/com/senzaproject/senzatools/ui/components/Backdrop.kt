package com.senzaproject.senzatools.ui.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Layer berisi HANYA latar aplikasi (gradasi/wallpaper), tanpa kartu. Kartu kaca mem-blur potongan layer ini
 * tepat di belakangnya sehingga terlihat "kaca bening" (latar kelihatan, tapi teks tetap terbaca).
 * Null = tidak ada (kartu memakai isi pekat biasa).
 */
val LocalGlassBackdrop = staticCompositionLocalOf<GraphicsLayer?> { null }

/** Blur latar (RenderEffect) hanya ada di Android 12+. Di bawah itu, isi kartu dibuat lebih pekat supaya teks terbaca. */
val BlurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Menggambar potongan [source] yang ada di belakang composable ini, diburamkan sebesar [radius].
 * [origin] = posisi composable ini terhadap root (sama dengan titik asal [source], yaitu layar penuh).
 *
 * Blur dipasang pada GraphicsLayer khusus (bukan lewat graphicsLayer{} modifier) supaya benar-benar menerapkan
 * RenderEffect pada hasil rekaman. Pasang `.clip(bentuk)` SEBELUM modifier ini.
 */
@Composable
fun Modifier.backdropBlur(source: GraphicsLayer, radius: Dp, origin: () -> Offset): Modifier {
    val layer = rememberGraphicsLayer()
    val px = with(LocalDensity.current) { radius.toPx() }
    return this.drawBehind {
        val o = origin()
        layer.renderEffect = if (BlurSupported) BlurEffect(px, px, TileMode.Clamp) else null
        layer.record(this, layoutDirection, IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))) {
            translate(-o.x, -o.y) { drawLayer(source) }
        }
        drawLayer(layer)
    }
}
