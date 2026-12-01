package com.senzaproject.senzatools.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senzaproject.senzatools.di.ServiceLocator
import com.senzaproject.senzatools.i18n.tr
import com.senzaproject.senzatools.platform.root.RootPower
import com.senzaproject.senzatools.ui.theme.LocalGlass
import kotlinx.coroutines.launch

private class PowerItem(val label: String, val icon: ImageVector, val cmd: String, val note: String)

private val POWER_ITEMS = listOf(
    PowerItem("Reboot", Icons.Rounded.RestartAlt, RootPower.command(), "Restart normal. Mencoba beberapa metode berurutan (svc, reboot, sys.powerctl, SysRq) sampai perangkat benar-benar restart."),
    PowerItem("Reboot ke Recovery", Icons.Rounded.SettingsBackupRestore, RootPower.command("recovery"), "Masuk mode recovery."),
    PowerItem("Reboot ke Bootloader", Icons.Rounded.Usb, RootPower.command("bootloader"), "Masuk mode bootloader/fastboot."),
    PowerItem("Reboot ke Fastbootd", Icons.Rounded.Bolt, RootPower.command("fastboot"), "Fastbootd (userspace), butuh dynamic partitions."),
    PowerItem("Restart UI (soft reboot)", Icons.Rounded.Refresh, "setprop ctl.restart zygote", "Restart framework tanpa boot ulang penuh. Aplikasi akan tertutup."),
    PowerItem("Matikan", Icons.Rounded.PowerSettingsNew, "svc power shutdown || reboot -p", "Mematikan perangkat.")
)

/** Tombol daya bulat yang selalu tampil di kanan atas. Ketuk untuk memilih aksi; setiap aksi meminta konfirmasi. */
@Composable
fun PowerButton(s: ServiceLocator, modifier: Modifier = Modifier) {
    val g = LocalGlass.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by s.access.state.collectAsState()
    val rootOk = st.let { s.access.isRootVerified }
    var menu by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PowerItem?>(null) }

    Box(
        modifier
            .size(40.dp)
            .shadow(4.dp, CircleShape)
            .clip(CircleShape)
            .background(g.bgTop)
            .border(1.dp, g.borderHi, CircleShape)
            .clickable { menu = true },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.PowerSettingsNew, tr("Menu daya"), tint = g.text, modifier = Modifier.size(20.dp))
    }

    if (menu) AlertDialog(
        onDismissRequest = { menu = false },
        containerColor = g.glassFill,
        shape = RoundedCornerShape(16.dp),
        title = { Text(tr("Menu daya"), color = g.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!rootOk) Caption("Butuh akses root. Izinkan di root manager, lalu tekan Minta izin root di Tools → Akses.", color = g.warn)
                POWER_ITEMS.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .alpha(if (rootOk) 1f else 0.45f)
                            .clip(RoundedCornerShape(12.dp))
                            .then(if (rootOk) Modifier.clickable { menu = false; pending = item } else Modifier)
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        IconBadge(item.icon)
                        Text(tr(item.label), color = g.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { menu = false }) { Text(tr("Tutup"), color = g.textDim) } }
    )

    pending?.let { a ->
        ConfirmDialog(
            title = "${a.label}?",
            message = "${a.note}\n\nSimpan pekerjaan di aplikasi lain dulu. Aksi dijalankan sebagai root dan dicatat di Log.",
            confirmText = "Jalankan",
            danger = true,
            onConfirm = {
                pending = null
                scope.launch {
                    val r = s.access.runRootEdit(a.cmd, a.label)
                    if (!r.ok) Toast.makeText(ctx, "Gagal: ${r.output.take(120)}", Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { pending = null }
        )
    }
}
