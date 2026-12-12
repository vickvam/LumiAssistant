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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import java.util.Date
import java.util.Locale

@Composable
fun GradientHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    bottom: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Box(
        Modifier.fillMaxWidth()
            .background(LumiColors.gradientH)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Color.White)
                }
            } else {
                Spacer(Modifier.width(8.dp))
                LumiLogo(36.dp)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions()
        }
    }
}

@Composable
private fun HeaderWithBottom(header: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(LumiColors.gradientH)) {
        header()
        Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) { bottom() }
    }
}

@Composable
fun HeaderPill(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.2f))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp)
    ) { Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

@Composable
fun HeaderTextButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(text, color = Color.White, fontSize = 14.sp) }
}

private val dateFmt = SimpleDateFormat("d MMM, HH:mm", Locale("id", "ID"))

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
    val running by vm.running.collectAsState()
    var toDelete by remember { mutableStateOf<Conversation?>(null) }

    Scaffold(
        topBar = {
            HeaderWithBottom(
                header = {
                    GradientHeader("Lumi Assistant", "Chat dengan AI, solo atau tim") {
                        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Pengaturan", tint = Color.White) }
                    }
                },
                bottom = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeaderPill("🔌 Provider", onProviders)
                        HeaderPill("🧩 Skill", onSkills)
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNew,
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Percakapan baru") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        },
    ) { pad ->
        if (conversations.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                LumiLogo(96.dp)
                Spacer(Modifier.size(16.dp))
                Text("Halo! Aku Lumi ✨", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.size(8.dp))
                Text(
                    if (providers.isEmpty()) "Mulai dengan menambahkan provider API (OpenRouter, SinarCloud, dll) di menu Provider."
                    else "Tekan \"Percakapan baru\" untuk mulai chat solo atau membentuk tim sampai 10 model AI.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (providers.isEmpty()) {
                    Spacer(Modifier.size(12.dp))
                    TextButton(onClick = onProviders) { Text("Tambah provider") }
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(conversations, key = { it.id }) { c ->
                    ConversationRow(c, c.id in running, onClick = { onOpen(c.id) }, onDelete = { toDelete = c })
                }
            }
        }
    }

    toDelete?.let { c -> DeleteConversationDialog(vm, c) { toDelete = null } }
}

@Composable
private fun ConversationRow(c: Conversation, running: Boolean, onClick: () -> Unit, onDelete: () -> Unit) {
    SectionCard(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val emoji = if (c.mode == "team") "👥" else Roles.byId(c.members.firstOrNull()?.roleId).emoji
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(LumiColors.gradient),
                contentAlignment = Alignment.Center,
            ) { Text(emoji, fontSize = 20.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val info = buildString {
                    append(if (c.mode == "team") "Team · ${c.members.size} model" else "Solo")
                    append(" · ").append(dateFmt.format(Date(c.updatedAt)))
                    if (c.repo != null) append(" · GitHub")
                    if (running) append(" · sedang menjawab…")
                }
                Text(info, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            TextButton(onClick = onDelete) { Text("Hapus", color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        }
    }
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
