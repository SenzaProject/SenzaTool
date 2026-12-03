package com.senzaproject.senzatools.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senzaproject.senzatools.i18n.tr
import com.senzaproject.senzatools.ui.theme.LocalGlass

/** Satu fitur di menu: judul, ikon, dan isinya. */
class Feature(val title: String, val icon: ImageVector, val content: @Composable () -> Unit)

/** Kumpulan fitur yang fungsinya berdekatan. */
class FeatureGroup(val title: String, val items: List<Feature>)

/**
 * Menu berkelompok: halaman awal berisi kartu-kartu fitur (ikon + nama) per kelompok; ketuk satu untuk membuka isinya.
 * Tombol kembali sistem / baris "Kembali" menutup fitur dan kembali ke daftar.
 */
@Composable
fun FeatureHub(title: String, subtitle: String?, groups: List<FeatureGroup>) {
    var sel by rememberSaveable { mutableStateOf(-1) }
    val flat = groups.flatMap { g -> g.items.map { g.title to it } }
    val cur = flat.getOrNull(sel)
    BackHandler(enabled = cur != null) { sel = -1 }

    if (cur == null) {
        ScreenScaffold(title, subtitle) {
            var offset = 0
            groups.forEach { grp ->
                SectionLabel(grp.title)
                val base = offset
                grp.items.chunked(2).forEachIndexed { r, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEachIndexed { c, f -> FeatureTile(f, Modifier.weight(1f)) { sel = base + r * 2 + c } }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                offset += grp.items.size
            }
        }
    } else {
        val feature = cur.second
        ScreenScaffold(feature.title, cur.first) {
            BackRow(title) { sel = -1 }
            feature.content()
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        tr(text).uppercase(),
        Modifier.padding(start = 2.dp, top = 6.dp),
        color = LocalGlass.current.textDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp
    )
}

@Composable
private fun FeatureTile(f: Feature, modifier: Modifier, onClick: () -> Unit) {
    val g = LocalGlass.current
    val spec = com.senzaproject.senzatools.ui.theme.LocalStyleSpec.current
    val shape = if (spec.glass) RoundedCornerShape(spec.cardRadius * 0.75f) else RoundedCornerShape(14.dp)
    val alpha = if (spec.glass) minOf(com.senzaproject.senzatools.ui.theme.LocalCardAlpha.current, spec.cardAlpha) else 1f
    Row(
        modifier
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(g.glassFill.copy(alpha = alpha))
            .then(
                if (spec.glass) Modifier.background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color.White.copy(alpha = spec.shine), androidx.compose.ui.graphics.Color.Transparent))
                ) else Modifier
            )
            .border(
                1.dp,
                if (spec.glass) androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f), androidx.compose.ui.graphics.Color.White.copy(alpha = 0.5f)))
                else androidx.compose.ui.graphics.SolidColor(g.borderLo),
                shape
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        IconBadge(f.icon)
        Text(tr(f.title), Modifier.weight(1f), color = g.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2)
    }
}

/** Ikon dalam kotak membulat berlatar aksen lembut. */
@Composable
fun IconBadge(icon: ImageVector, size: Dp = 36.dp) {
    val g = LocalGlass.current
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(g.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = g.accent, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
private fun BackRow(parent: String, onBack: () -> Unit) {
    val g = LocalGlass.current
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onBack).padding(end = 10.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr("Kembali"), tint = g.accent, modifier = Modifier.size(18.dp))
        Text(tr(parent), color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Baris chip bergulir dengan ikon di depan tiap pilihan. */
@Composable
fun IconChipRow(items: List<Pair<String, ImageVector>>, selected: Int, onSelect: (Int) -> Unit) {
    val g = LocalGlass.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, item ->
            val on = i == selected
            val shape = RoundedCornerShape(50)
            val fg = if (on) androidx.compose.ui.graphics.Color.White else g.text
            Row(
                Modifier
                    .clip(shape)
                    .background(if (on) g.accent else g.glassFillStrong)
                    .border(1.dp, if (on) androidx.compose.ui.graphics.Color.Transparent else g.borderLo, shape)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(item.second, null, tint = fg, modifier = Modifier.size(16.dp))
                Text(tr(item.first), color = fg, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}
