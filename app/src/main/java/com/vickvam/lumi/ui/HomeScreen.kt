package com.vickvam.lumi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.foundation.border
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vickvam.lumi.core.Roles
import com.vickvam.lumi.data.Conversation
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Bar atas melayang bergaya kaca (dipakai semua layar). */
@Composable
fun GradientHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Box(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp), glassColor(), glassBorder())
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = MaterialTheme.colorScheme.onSurface)
                }
            } else {
                Spacer(Modifier.width(6.dp))
                LumiLogo(34.dp)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(
                    subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            actions()
        }
    }
}

private val dateFmt = SimpleDateFormat("d MMM, HH:mm", Locale("id", "ID"))

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 4..10 -> "Selamat pagi"
    in 11..14 -> "Selamat siang"
    in 15..17 -> "Selamat sore"
    else -> "Selamat malam"
}

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onProviders: () -> Unit,
    onSkills: () -> Unit,
    onSettings: () -> Unit,
) {
    val conversations by vm.store.conversations.collectAsState()
    val providers by vm.store.providers.collectAsState()
    val skills by vm.store.skills.collectAsState()
    val settings by vm.store.settings.collectAsState()
    val running by vm.running.collectAsState()
    var toDelete by remember { mutableStateOf<Conversation?>(null) }

    Scaffold(containerColor = Color.Transparent) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = 12.dp)
                        .glass(RoundedCornerShape(28.dp), glassColor(), glassBorder())
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).background(LumiColors.Sky.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center,
                    ) { LumiLogo(42.dp) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Lumi Assistant",
                            style = androidx.compose.ui.text.TextStyle(brush = LumiColors.gradientH, fontWeight = FontWeight.Bold, fontSize = 21.sp),
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val connected = settings.githubLogin != null
                            Box(Modifier.size(7.dp).clip(CircleShape).background(if (connected) Color(0xFF2EBD6B) else Color(0xFFE0A100)))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                settings.githubLogin?.let { "GitHub · $it" } ?: "GitHub belum terhubung",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }
                    }
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), CircleShape)
                            .clickable(onClick = onSettings),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Settings, "Pengaturan", tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            item {
                Column(Modifier.padding(top = 18.dp, bottom = 4.dp)) {
                    Text("${greeting()} 👋", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Mau kerjakan apa hari ini?", fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
                }
            }
            item {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(LumiColors.gradient)
                        .clickable(onClick = onNew).padding(20.dp)
                ) {
                    Column {
                        Text("✨  Percakapan baru", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Spacer(Modifier.height(4.dp))
                        Text("Solo atau tim hingga 10 AI", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, maxLines = 1)
                        Spacer(Modifier.height(14.dp))
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Color.White)
                                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Mulai", color = LumiColors.Deep, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(Modifier.width(10.dp))
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).background(LumiColors.gradientH),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuickTile("🔌", "Provider", "${providers.size} terhubung", Modifier.weight(1f), onProviders)
                    QuickTile("🧩", "Skill", "${skills.size} terpasang", Modifier.weight(1f), onSkills)
                }
            }
            item {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Riwayat", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    if (conversations.isNotEmpty()) Text(
                        "${conversations.size} percakapan", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (conversations.isEmpty()) item {
                SectionCard {
                    Text(
                        if (providers.isEmpty()) "Belum ada percakapan. Mulai dengan menambahkan provider API (OpenRouter, SinarCloud, dll)."
                        else "Belum ada percakapan. Tekan kartu biru di atas untuk mulai.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
                    )
                }
            }
            items(conversations, key = { it.id }) { c ->
                ConversationRow(c, c.id in running, onClick = { onOpen(c.id) }, onDelete = { toDelete = c })
            }
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }

    toDelete?.let { c -> DeleteConversationDialog(vm, c) { toDelete = null } }
}

@Composable
private fun QuickTile(emoji: String, title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.glass(RoundedCornerShape(22.dp), glassColor(), glassBorder()).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(emoji, 40.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun ConversationRow(c: Conversation, running: Boolean, onClick: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp), glassColor(), glassBorder())
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val role = Roles.byId(c.members.firstOrNull()?.roleId)
        IconBadge(if (c.mode == "team") "👥" else role.emoji, 46.dp, tint = if (c.mode == "team") Color(0xFF7C5CFF) else LumiColors.Blue)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            val meta = buildString {
                append(if (c.mode == "team") "Team · ${c.members.size} model" else "Solo")
                if (c.repo != null) append(" · GitHub")
                append(" · ").append(dateFmt.format(Date(c.updatedAt)))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(LumiColors.Blue))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (running) "Sedang menjawab…" else meta,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error.copy(alpha = 0.10f))
                .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f), CircleShape)
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Delete, "Hapus", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
fun Tag(text: String, highlight: Boolean = false) {
    Text(
        text, fontSize = 10.sp, fontWeight = FontWeight.Medium,
        color = if (highlight) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.clip(RoundedCornerShape(6.dp))
            .then(if (highlight) Modifier.background(LumiColors.gradientH) else Modifier.background(MaterialTheme.colorScheme.primaryContainer))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        maxLines = 1,
    )
}

@Composable
fun DeleteConversationDialog(vm: MainViewModel, c: Conversation, onDone: () -> Unit) {
    var alsoRepo by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Hapus percakapan?") },
        text = {
            Column {
                Text("\"${c.title}\" akan dihapus dari HP beserta lampiran dan gambarnya.")
                if (c.repo != null) {
                    Spacer(Modifier.size(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(alsoRepo, { alsoRepo = it })
                        Text("Hapus juga repo GitHub ${c.repo} (riwayat & build ikut terhapus permanen)", fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.deleteConversation(c.id, alsoRepo && c.repo != null); onDone() }) {
                Text("Hapus", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Batal") } },
    )
}
