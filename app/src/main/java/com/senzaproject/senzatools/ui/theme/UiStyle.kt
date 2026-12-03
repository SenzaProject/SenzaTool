package com.senzaproject.senzatools.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Gaya tampilan (Custom UI). Urutan = nilai yang disimpan di preferensi. */
enum class UiStyle(val label: String, val desc: String) {
    DEFAULT("Default", "Tampilan datar bawaan: kartu solid, sudut sedang."),
    LIQUID("Liquid Glass", "Kaca cair ala iOS 27: tembus pandang, tepi spekuler terang, pembiasan dan bar menu berlensa di atas latar warna berpendar."),
    SOFT("Soft Liquid Glass", "Versi kaca yang lebih lembut: pastel, sudut sangat bulat, kaca berembun dengan pembiasan halus dan bayangan lembut."),
    CYBER("Cyber", "Gelap dengan garis neon cyan dan magenta, sudut terpotong, latar berpola kisi. Selalu memakai tema gelap.");

    companion object {
        fun from(i: Int): UiStyle = values().getOrNull(i) ?: DEFAULT
    }
}

/** Parameter bentuk dan efek yang dipakai komponen (kartu, tombol, chip, bar bawah). */
data class StyleSpec(
    val style: UiStyle,
    val cardRadius: Dp,
    val buttonRadius: Dp,
    val cardAlpha: Float,
    val shine: Float
) {
    val cyber: Boolean get() = style == UiStyle.CYBER
    val glass: Boolean get() = style == UiStyle.LIQUID || style == UiStyle.SOFT

    fun cardShape(): Shape = if (cyber) CutCornerShape(topEnd = 14.dp, bottomStart = 14.dp) else RoundedCornerShape(cardRadius)
    fun buttonShape(): Shape = if (cyber) CutCornerShape(topEnd = 9.dp, bottomStart = 9.dp) else RoundedCornerShape(buttonRadius)
    fun chipShape(): Shape = if (cyber) CutCornerShape(topEnd = 8.dp, bottomStart = 8.dp) else RoundedCornerShape(50)
}

fun specFor(style: UiStyle): StyleSpec = when (style) {
    UiStyle.DEFAULT -> StyleSpec(style, 14.dp, 10.dp, 1f, 0f)
    UiStyle.LIQUID -> StyleSpec(style, 26.dp, 22.dp, 0.46f, 0.30f)
    UiStyle.SOFT -> StyleSpec(style, 30.dp, 24.dp, 0.68f, 0.12f)
    UiStyle.CYBER -> StyleSpec(style, 4.dp, 4.dp, 0.88f, 0f)
}

val LocalStyleSpec = staticCompositionLocalOf { specFor(UiStyle.DEFAULT) }

private val LiquidDark = GlassPalette(
    dark = true, bgTop = Color(0xFF0B1030), bgBottom = Color(0xFF1A0F3A),
    blob1 = Color(0xFF3B5BFF), blob2 = Color(0xFF00B8D9), blob3 = Color(0xFFB347FF),
    glassFill = Color(0xFF1B2145), glassFillStrong = Color(0xFF283060),
    borderHi = Color(0xFF6E7BC9), borderLo = Color(0xFF3A4380),
    text = Color(0xFFF2F4FF), textDim = Color(0xFFA3AAD6),
    accent = Color(0xFF7C8CFF), accent2 = Color(0xFF38D6F0),
    good = Color(0xFF4ADE80), warn = Color(0xFFFBBF24), bad = Color(0xFFFF6B7A)
)

private val LiquidLight = GlassPalette(
    dark = false, bgTop = Color(0xFFCFDCFF), bgBottom = Color(0xFFEBD3FF),
    blob1 = Color(0xFF6F8BFF), blob2 = Color(0xFF55D0E8), blob3 = Color(0xFFD08CFF),
    glassFill = Color(0xFFFFFFFF), glassFillStrong = Color(0xFFE8EDFF),
    borderHi = Color(0xFFB9C4F0), borderLo = Color(0xFFD3DAF5),
    text = Color(0xFF14182B), textDim = Color(0xFF55608A),
    accent = Color(0xFF3F51F0), accent2 = Color(0xFF0891B2),
    good = Color(0xFF15803D), warn = Color(0xFFB45309), bad = Color(0xFFC81E3A)
)

private val SoftDark = GlassPalette(
    dark = true, bgTop = Color(0xFF161824), bgBottom = Color(0xFF201E2E),
    blob1 = Color(0xFF5A5F8F), blob2 = Color(0xFF4E7A86), blob3 = Color(0xFF7E6490),
    glassFill = Color(0xFF262938), glassFillStrong = Color(0xFF30344A),
    borderHi = Color(0xFF454A63), borderLo = Color(0xFF383C52),
    text = Color(0xFFEDEEF5), textDim = Color(0xFF9A9FB8),
    accent = Color(0xFF9FA8FF), accent2 = Color(0xFF8FD3DE),
    good = Color(0xFF4ADE80), warn = Color(0xFFFBBF24), bad = Color(0xFFFF6B7A)
)

private val SoftLight = GlassPalette(
    dark = false, bgTop = Color(0xFFEDE6FB), bgBottom = Color(0xFFFCE7E2),
    blob1 = Color(0xFFB5ACF4), blob2 = Color(0xFFA5DCE9), blob3 = Color(0xFFF6B5CB),
    glassFill = Color(0xFFFFFFFF), glassFillStrong = Color(0xFFF0ECF8),
    borderHi = Color(0xFFDCD6EC), borderLo = Color(0xFFE8E3F2),
    text = Color(0xFF2A2740), textDim = Color(0xFF6E6A8A),
    accent = Color(0xFF6E63E8), accent2 = Color(0xFF3FA7B8),
    good = Color(0xFF15803D), warn = Color(0xFFB45309), bad = Color(0xFFC81E3A)
)

private val CyberPalette = GlassPalette(
    dark = true, bgTop = Color(0xFF05060D), bgBottom = Color(0xFF0A0614),
    blob1 = Color(0xFF00F0FF), blob2 = Color(0xFFFF2BD6), blob3 = Color(0xFF7B2CFF),
    glassFill = Color(0xFF0B1020), glassFillStrong = Color(0xFF121A33),
    borderHi = Color(0xFF00B8C4), borderLo = Color(0xFF1C2A4A),
    text = Color(0xFFE6FBFF), textDim = Color(0xFF7FA3B8),
    accent = Color(0xFF00F0FF), accent2 = Color(0xFFFF2BD6),
    good = Color(0xFF39FF14), warn = Color(0xFFFFE600), bad = Color(0xFFFF3860)
)

fun paletteFor(style: UiStyle, dark: Boolean): GlassPalette = when (style) {
    UiStyle.DEFAULT -> if (dark) DarkPalette else LightPalette
    UiStyle.LIQUID -> if (dark) LiquidDark else LiquidLight
    UiStyle.SOFT -> if (dark) SoftDark else SoftLight
    UiStyle.CYBER -> CyberPalette
}
