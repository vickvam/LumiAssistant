package com.vickvam.lumi.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.vickvam.lumi.core.Files
import com.vickvam.lumi.api.NativeWeb
import com.vickvam.lumi.data.ModelRef
import com.vickvam.lumi.core.Roles
import com.vickvam.lumi.data.Attachment
import com.vickvam.lumi.data.Conversation
import com.vickvam.lumi.data.Message
import com.vickvam.lumi.data.MsgKind
import com.vickvam.lumi.data.Stats
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ChatScreen(vm: MainViewModel, convId: String, onBack: () -> Unit) {
    val conversations by vm.store.conversations.collectAsState()
    val conv = conversations.firstOrNull { it.id == convId }
    if (conv == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val running by vm.running.collectAsState()
    val busy by vm.busy.collectAsState()
    val skills by vm.store.skills.collectAsState()
    val isRunning = convId in running
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    val pending = remember { mutableStateListOf<Attachment>() }
    var importing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var gitConfig by remember(conv.id) { mutableStateOf(false) }
    GitDialogs(vm, conv, gitConfig) { gitConfig = false }
    var showStats by remember { mutableStateOf(false) }
    var showWeb by remember(convId) { mutableStateOf(false) }
    var showSkills by remember { mutableStateOf(false) }
    var showSummary by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    fun importUris(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        importing = true
        scope.launch {
            pending.addAll(vm.importAttachments(uris))
            importing = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importUris(it) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { importUris(it) }
    var cameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) importUris(listOf(u))
    }
    fun openCamera() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "Foto_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        cameraUri = uri
        try { camera.launch(uri) } catch (e: Exception) { vm.toast("Kamera tidak tersedia") }
    }

    // Daftar chat memakai reverseLayout: pesan terbaru menempel di bawah dan ikut tumbuh saat jawaban mengalir.
    androidx.compose.runtime.DisposableEffect(convId) {
        val runs = (context.applicationContext as com.vickvam.lumi.LumiApp).runs
        runs.openConversation = convId
        onDispose { if (runs.openConversation == convId) runs.openConversation = null }
    }
    LaunchedEffect(conv.messages.size) {
        if (conv.messages.isNotEmpty()) listState.animateScrollToItem(0)
    }
    val jumpToLatest: () -> Unit = { scope.launch { listState.animateScrollToItem(0) } }

    val subtitle = if (conv.mode == "team") "Team · ${conv.members.size} model" else vm.store.modelLabel(conv.members.firstOrNull()?.model)
    val actionSkills = skills.filter { it.id in conv.activeSkills && it.workflow != null }

    androidx.activity.compose.BackHandler(enabled = viewer != null) { viewer = null }
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            GradientHeader(conv.title, subtitle, onBack = onBack) {
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.MoreVert, "Menu percakapan", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("GitHub di chat") }, enabled = !isRunning,
                            onClick = { menu = false; gitConfig = true })
                        DropdownMenuItem(text = { Text("Pencarian web · " + webState(vm,conv)) },
                            enabled = !isRunning, onClick = { menu = false; showWeb = true })
                        DropdownMenuItem(text = { Text("📊 Statistik token") }, onClick = { showStats = true; menu = false })
                        DropdownMenuItem(text = { Text("🧩 Skill percakapan") }, onClick = { showSkills = true; menu = false })
                        if (conv.summary != null) DropdownMenuItem(text = { Text("📝 Lihat rangkuman") }, onClick = { showSummary = true; menu = false })
                        if (conv.repo != null) {
                            val uri = LocalUriHandler.current
                            DropdownMenuItem(text = { Text("🐙 Buka repo GitHub") }, onClick = { uri.openUri("https://github.com/${conv.repo}"); menu = false })
                        }
                        DropdownMenuItem(text = { Text("🗑️ Hapus percakapan", color = MaterialTheme.colorScheme.error) }, onClick = { confirmDelete = true; menu = false })
                    }
                }
            }
        },
        bottomBar = {
            InputBar(
                vm, conv, input, { input = it }, pending, importing, isRunning,
                onCamera = { openCamera() },
                onGallery = { gallery.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onDocument = { picker.launch(arrayOf("*/*")) },
                onSend = {
                    vm.send(convId, input, pending.toList())
                    input = ""; pending.clear()
                },
                onStop = { vm.stop(convId) },
                onWeb = { showWeb = true },
            )
        },
    ) { pad ->
        LazyColumn(
            state = listState,
            reverseLayout = true,
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (conv.messages.isEmpty()) item {
                EmptyChatHint(conv)
            }
            val reversed = conv.messages.asReversed()
            itemsIndexed(reversed, key = { _, m -> m.id }) { revIndex, m ->
                val index = conv.messages.lastIndex - revIndex
                Column {
                    if (conv.summary != null && index == conv.summarizedUpTo && index > 0) {
                        SummaryDivider { showSummary = true }
                        Spacer(Modifier.size(10.dp))
                    }
                    when {
                        m.kind == MsgKind.TOOL_RESULT -> ToolResultCard(
                            m, isLast = index == conv.messages.lastIndex && !isRunning,
                            onExplain = { vm.continueConversation(convId) },
                        )
                        m.role == "user" -> UserBubble(vm, m, actionSkills.map { it.id to it.name }, busy, onRunSkill = { sid -> vm.runSkill(convId, m.id, sid) }, onView = { viewer = it })
                        else -> AssistantBubble(
                            vm, conv, m, busy, onView = { viewer = it }, onExpandThinking = jumpToLatest,
                            canRetry = !isRunning && m.error != null && index >= conv.messages.indexOfLast { it.role == "user" },
                            onRetry = { vm.retry(convId) },
                            canChoose = !isRunning && index == conv.messages.lastIndex,
                            onChoose = { choice -> vm.send(convId, choice, emptyList()) },
                        )
                    }
                }
            }
        }
    }

    viewer?.let { path -> ImageViewer(vm, path) { viewer = null } }
    }

    if (showStats) StatsDialog(vm, conv) { showStats = false }
    if (showSummary) AlertDialog(
        onDismissRequest = { showSummary = false },
        title = { Text("Rangkuman percakapan") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { MarkdownText(conv.summary ?: "-") } },
        confirmButton = { TextButton(onClick = { showSummary = false }) { Text("Tutup") } },
    )
    if (showWeb) {
        fun choose(enabled: Boolean, api: Boolean) {
            vm.store.editConversation(convId, persist = true) { it.copy(webSearch = enabled, apiWeb = api) }
            showWeb = false
        }
        AlertDialog(onDismissRequest = { showWeb = false }, title = { Text("Web bawaan provider") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Deteksi otomatis · " + webState(vm,conv),fontWeight = FontWeight.SemiBold)
                    webRefs(conv).forEach { ref ->
                        val provider = vm.store.provider(ref.providerId)
                        val route = NativeWeb.route(provider,ref.modelId)
                        val state = when {
                            ref.modelId.contains(":online",true) -> "Varian :online diblokir"
                            route == NativeWeb.NONE && provider?.baseUrl?.trimEnd('/') == "https://openrouter.ai/api/v1" ->
                                "Lumi hanya mengaktifkan web OpenRouter untuk model Perplexity Sonar. Model ini belum didukung."
                            route == NativeWeb.NONE -> "Lumi belum bisa memastikan dukungan web bawaan model ini."
                            route == NativeWeb.SONAR && conv.git != null -> "Tidak tersedia di chat GitHub"
                            route == NativeWeb.SONAR -> "Sonar · web menyatu dengan model"
                            route.enabled(conv) -> route.label + " · otomatis jika diizinkan akun"
                            else -> route.label + " · mati"
                        }
                        Text("${provider?.name ?: "Provider"} · ${vm.store.modelLabel(ref)}\n$state", fontSize = 13.sp)
                    }
                    Text("Lumi tidak menambahkan mesin pencari eksternal. Plugin pencarian OpenRouter tidak dipakai karena bisa beralih mesin. Pilih model lain jika ingin mematikan web Sonar.",fontSize = 12.sp)
                    Text("OpenAI API dan xAI langsung bisa mengenakan biaya pencarian. Di chat GitHub setiap kueri memerlukan persetujuan.",fontSize = 12.sp)
                    OutlinedButton(onClick = { choose(true,true) }, modifier = Modifier.fillMaxWidth()) { Text("Aktifkan termasuk API berbayar") }
                    OutlinedButton(onClick = { choose(true,false) }, modifier = Modifier.fillMaxWidth()) { Text("ChatGPT dan Sonar saja") }
                    TextButton(onClick = { choose(false,false) }) { Text("Matikan web") }
                }
            }, confirmButton = { TextButton(onClick = { showWeb = false }) { Text("Tutup") } })
    }
    if (showSkills) {
        AlertDialog(
            onDismissRequest = { showSkills = false },
            title = { Text("Skill aktif di percakapan ini") },
            text = {
                SkillSelector(skills, conv.activeSkills) { ids -> vm.setActiveSkills(convId, ids) }
            },
            confirmButton = { TextButton(onClick = { showSkills = false }) { Text("Selesai") } },
        )
    }
    if (confirmDelete) DeleteConversationDialog(vm, conv) { confirmDelete = false }
}

@Composable
private fun EmptyChatHint(conv: Conversation) {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        LumiLogo(72.dp)
        Spacer(Modifier.size(12.dp))
        if (conv.mode == "team") {
            Text("Tim siap bekerja", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.size(6.dp))
            Text(
                conv.members.joinToString("  ") { Roles.byId(it.roleId).let { r -> "${r.emoji} ${r.name}" } },
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
            )
        } else {
            Text("Mau ngobrol apa hari ini?", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SummaryDivider(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f))
        Text(
            "  📝 Percakapan sebelumnya dirangkum · lihat  ",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
        )
        HorizontalDivider(Modifier.weight(1f))
    }
}

@Composable
private fun AttachmentChips(atts: List<Attachment>, light: Boolean, onView: (String) -> Unit, onRemove: ((Attachment) -> Unit)? = null) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        atts.forEach { a ->
            if (a.isImage) {
                Box {
                    LocalImage(a.path, Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).clickable { onView(a.path) }, maxPx = 300, crop = true)
                    if (onRemove != null) Text(
                        "✕", color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.TopEnd).clip(CircleShape).background(Color(0x99000000))
                            .clickable { onRemove(a) }.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            } else {
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (light) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "📄 ${a.name} · ${Files.humanSize(a.size)}",
                        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (light) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.widthIn(max = 220.dp),
                    )
                    if (onRemove != null) Text(" ✕", fontSize = 12.sp, modifier = Modifier.clickable { onRemove(a) })
                }
            }
        }
    }
}

@Composable
private fun UserBubble(
    vm: MainViewModel,
    m: Message,
    actionSkills: List<Pair<String, String>>,
    busy: Set<String>,
    onRunSkill: (String) -> Unit,
    onView: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                .background(LumiColors.gradient).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (m.attachments.isNotEmpty()) AttachmentChips(m.attachments, light = true, onView = onView)
            if (m.content.isNotBlank()) Text(m.content, color = Color.White)
        }
        if (m.attachments.isNotEmpty() && actionSkills.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                actionSkills.forEach { (id, name) ->
                    TextButton(onClick = { onRunSkill(id) }, enabled = "skill_${m.id}" !in busy) {
                        Text("⚙️ Jalankan $name di GitHub", fontSize = 12.sp)
                    }
                }
            }
        }
        m.skillRun?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (m.attachments.any { !it.isImage }) {
            Row {
                m.attachments.filter { !it.isImage }.forEach { a ->
                    TextButton(onClick = { vm.downloadAttachment(a) }) { Text("⬇ ${a.name.take(18)}", fontSize = 11.sp) }
                }
            }
        }
    }
}

@Composable
private fun ToolResultCard(m: Message, isLast: Boolean, onExplain: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("📦 Hasil dari GitHub Actions", fontWeight = FontWeight.SemiBold)
            Text(
                if (expanded) m.content else m.content.take(500),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 8, overflow = TextOverflow.Ellipsis,
            )
            Row {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Lihat lebih sedikit" else "Lihat lebih banyak") }
                if (isLast) TextButton(onClick = onExplain) { Text("Minta AI menjelaskan") }
            }
        }
    }
}

@Composable
private fun AssistantBubble(
    vm: MainViewModel,
    conv: Conversation,
    m: Message,
    busy: Set<String>,
    onView: (String) -> Unit,
    onExpandThinking: () -> Unit,
    canRetry: Boolean,
    onRetry: () -> Unit,
    canChoose: Boolean = false,
    onChoose: (String) -> Unit = {},
) {
    val role = Roles.byId(m.authorRole)
    val isFinal = m.kind == MsgKind.FINAL
    val shape = RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(glassColor())
            .then(
                if (isFinal) Modifier.border(1.5.dp, LumiColors.gradient, shape)
                else Modifier.border(1.dp, glassBorder(), shape)
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(role.emoji, 30.dp, tint = Color(role.colorHex))
            Spacer(Modifier.size(8.dp))
            Column(Modifier.weight(1f)) {
                val label = when (m.kind) {
                    MsgKind.PLAN -> "${role.name} · Rencana"
                    MsgKind.FINAL -> "${role.name} · Jawaban akhir"
                    else -> role.name
                }
                Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color(role.colorHex))
                m.modelLabel?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (m.gitTrace.isNotBlank()) {
            var expanded by remember(m.id) { mutableStateOf(false) }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Tutup aktivitas GitHub" else "Aktivitas GitHub · ${m.gitTrace.lineSequence().last().take(45)}")
            }
            if (expanded) Text(m.gitTrace, fontSize = 12.sp)
        }
        if (m.gitSession != null && !m.streaming) {
            val uri = LocalUriHandler.current
            val links = remember(m.content, m.gitTrace) {
                Regex("""https://github[.]com/[a-zA-Z0-9_.%/#?=&+-]+""").findAll(m.content + "\n" + m.gitTrace)
                    .map { it.value.trimEnd('.') }.distinct().take(6).toList()
            }
            links.forEach { link ->
                OutlinedButton(onClick = { runCatching { uri.openUri(link) }.onFailure { vm.toast("Gagal membuka GitHub.") } }) {
                    Text(if (link.endsWith(".apk", true)) "Unduh · " + link.substringAfterLast('/') else link.removePrefix("https://github.com/"),
                        fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (m.reasoning.isNotBlank()) {
            ThinkingBox(
                m.reasoning, thinkingNow = m.streaming && m.content.isEmpty(), ms = m.reasoningMs,
                liveTps = if (m.content.isEmpty()) m.liveTps else 0.0,
                onExpand = { if (m.streaming) onExpandThinking() },
            )
        }
        val (bodyText, choices) = remember(m.content) { splitChoices(m.content) }
        if (m.content.isNotEmpty()) {
            val marked = remember(bodyText, m.citations) {
                if (m.citations.isEmpty()) bodyText else buildString {
                    var cursor = 0
                    m.citations.forEachIndexed { index, citation ->
                        val end = citation.end.coerceIn(cursor, bodyText.length)
                        append(bodyText, cursor, end)
                        append("【${index + 1}】")
                        cursor = end
                    }
                    append(bodyText, cursor, bodyText.length)
                }
            }
            MarkdownText(marked, citations = m.citations)
            if (m.usedWeb) {
                val uri = LocalUriHandler.current
                Text(if (m.citations.isEmpty()) "Pencarian web tanpa kutipan" else "Sumber web",
                    fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                m.citations.forEachIndexed { index, source ->
                    val domain = android.net.Uri.parse(source.url).host.orEmpty()
                    TextButton(onClick = {
                        runCatching { uri.openUri(source.url) }.onFailure { vm.toast("Tautan tidak bisa dibuka.") }
                    }) {
                        Text("${index + 1}. $domain · ${source.title}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (m.streaming && m.liveTps > 0) {
                Text(String.format("✍️ Mengetik · %.1f tok/dtk", m.liveTps), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
        } else if (m.streaming && m.reasoning.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
                Text(if (m.kind == MsgKind.PLAN) "Menyusun rencana…" else "Mengetik…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        m.images.forEach { path ->
            Column {
                LocalImage(path, Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(12.dp)).clickable { onView(path) })
                Row {
                    TextButton(onClick = { vm.downloadImage(path) }, enabled = "dl_$path" !in busy) { Text("⬇ Unduh") }
                    ShareButton(path)
                }
            }
        }
        if (choices.isNotEmpty() && !m.streaming) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(if (canChoose) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (canChoose) 0.35f else 0.1f), RoundedCornerShape(16.dp))
                            .clickable(enabled = canChoose) { onChoose(c) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(c, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium,
                            color = if (canChoose) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("→", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        m.error?.let {
            val friendly = if (it.contains("abort", true) || it.contains("reset", true) || it.contains("timeout", true) || it.contains("closed", true))
                "Koneksi terputus ($it). Tekan Coba lagi." else it
            Text("⚠️ $friendly", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            if (canRetry) OutlinedButton(onClick = onRetry) { Text("↻ Coba lagi") }
        }
        m.project?.let { ProjectCard(vm, conv, m, busy) }
        m.stats?.let { StatsRow(it) }
    }
}

@Composable
private fun ShareButton(path: String) {
    val ctx = LocalContext.current
    TextButton(onClick = { shareFile(ctx, path) }) { Text("↗ Bagikan") }
}

@Composable
private fun ProjectCard(vm: MainViewModel, conv: Conversation, m: Message, busy: Set<String>) {
    val p = m.project ?: return
    val ctx = LocalContext.current
    val statuses by vm.status.collectAsState()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(LumiColors.Sky.copy(alpha = 0.25f), LumiColors.Blue.copy(alpha = 0.18f))))
            .border(1.dp, LumiColors.Blue.copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "📦 Proyek · ${p.fileCount} file" + if (p.isAndroid) " · Android" else "",
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        p.status?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onPrimaryContainer) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.downloadProjectZip(conv.id, m.id) }, enabled = "zip_${m.id}" !in busy) {
                Text(if ("zip_${m.id}" in busy) "Menyimpan…" else "⬇ Unduh ZIP")
            }
            OutlinedButton(
                onClick = { vm.pushProject(conv.id, m.id) },
                enabled = "push_${m.id}" !in busy,
            ) {
                Text(
                    when {
                        "push_${m.id}" in busy -> "Mengirim…"
                        p.isAndroid -> "🐙 Push & build APK"
                        else -> "🐙 Push ke GitHub"
                    }
                )
            }
            if (p.apkUrl != null) {
                OutlinedButton(onClick = { vm.downloadApk(conv.id, m.id) }, enabled = "apk_${m.id}" !in busy) {
                    Text(if ("apk_${m.id}" in busy) "Mengunduh…" else "⬇ Unduh APK")
                }
            }
            p.repo?.let { r ->
                OutlinedButton(onClick = {
                    try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/$r")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        vm.setStatus("repo_${m.id}", "⚠️ Tidak ada browser untuk membuka github.com/$r")
                    }
                }) { Text("🔗 Buka repo") }
            }
        }
        listOf("zip_", "push_", "apk_", "repo_").mapNotNull { statuses[it + m.id] }.forEach { st ->
            Text(
                st, fontSize = 12.sp,
                color = if (st.startsWith("⚠️")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun InputBar(
    vm: MainViewModel,
    conv: Conversation,
    input: String,
    onInput: (String) -> Unit,
    pending: MutableList<Attachment>,
    importing: Boolean,
    isRunning: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onDocument: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onWeb: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars).imePadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .glass(RoundedCornerShape(28.dp), glassColor(), glassBorder())
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        if (conv.git != null) {
            Text("${conv.git.repo} · ${conv.git.branch} · ${gitMode(conv.git.mode)} · Web ${webState(vm,conv)}",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else if (conv.members.any { it.model?.providerId?.startsWith("plan-") == true }) {
            val handler = LocalUriHandler.current
            TextButton(onClick = { handler.openUri("https://chatgpt.com/settings/usage") }) {
                Text("Web " + webState(vm,conv) + " · Kuota ChatGPT", fontSize = 12.sp)
            }
        } else {
            TextButton(onClick = onWeb, enabled = !isRunning) {
                Text("Web · " + webState(vm, conv) + "  ›", fontSize = 12.sp)
            }
        }
        if (pending.isNotEmpty() || importing) {
            AttachmentChips(pending, light = false, onView = {}, onRemove = { pending.remove(it) })
            if (importing) Text("Menyalin file…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            vm.attachmentWarnings(conv, pending).forEach {
                Text(
                    it, fontSize = 11.sp,
                    color = if (it.startsWith("⚠️")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            Spacer(Modifier.size(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            var attachMenu by remember { mutableStateOf(false) }
            Box {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape)
                        .clickable { attachMenu = true },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Add, "Lampiran", tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                DropdownMenu(
                    expanded = attachMenu, onDismissRequest = { attachMenu = false },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    listOf(
                        Triple("📷", "Kamera", onCamera),
                        Triple("🖼️", "Galeri", onGallery),
                        Triple("📄", "Dokumen", onDocument),
                    ).forEachIndexed { i, (icon, label, action) ->
                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        DropdownMenuItem(
                            leadingIcon = { IconBadge(icon, 34.dp) },
                            text = { Text(label, fontWeight = FontWeight.Medium, fontSize = 15.sp) },
                            onClick = { attachMenu = false; action() },
                            modifier = Modifier.widthIn(min = 180.dp),
                        )
                    }
                }
            }
            androidx.compose.material3.TextField(
                value = input,
                onValueChange = onInput,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 160.dp),
                placeholder = { Text(if (conv.mode == "team") "Beri tugas ke tim…" else "Tanya apa saja…") },
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            val canSend = (input.isNotBlank() || pending.isNotEmpty()) && !importing
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .then(
                        when {
                            isRunning -> Modifier.background(MaterialTheme.colorScheme.error)
                            canSend -> Modifier.background(LumiColors.gradient)
                            else -> Modifier.graphicsLayer(alpha = 0.45f).background(LumiColors.gradient)
                        }
                    )
                    .clickable(enabled = isRunning || canSend) { if (isRunning) onStop() else onSend() },
                contentAlignment = Alignment.Center,
            ) {
                if (isRunning) Icon(Icons.Filled.Close, "Hentikan", tint = Color.White)
                else Icon(Icons.AutoMirrored.Filled.Send, "Kirim", tint = Color.White)
            }
        }
    }
}

@Composable
private fun StatsDialog(vm: MainViewModel, conv: Conversation, onDismiss: () -> Unit) {
    val withStats = conv.messages.filter { it.stats != null }
    fun sum(list: List<Message>) = list.mapNotNull { it.stats }.fold(Stats()) { a, s ->
        Stats(
            input = a.input + s.input, output = a.output + s.output, reasoning = a.reasoning + s.reasoning,
            cached = a.cached + s.cached, cost = if (a.cost == null && s.cost == null) null else (a.cost ?: 0.0) + (s.cost ?: 0.0),
        )
    }
    val total = sum(withStats)
    val avgTps = withStats.mapNotNull { it.stats?.tps }.takeIf { it.isNotEmpty() }?.average() ?: 0.0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Statistik token") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Total percakapan", fontWeight = FontWeight.SemiBold)
                Text(
                    "Input ${fmtK(total.input)} · Output ${fmtK(total.output)} · Reasoning ${fmtK(total.reasoning)} · " +
                        "Cache ${fmtK(total.cached)} · rata-rata ${String.format("%.1f", avgTps)} tok/dtk" +
                        (total.cost?.let { " · ${fmtCost(it)}" } ?: ""),
                    fontSize = 13.sp,
                )
                if (conv.mode == "team") {
                    HorizontalDivider()
                    withStats.groupBy { it.authorRole }.forEach { (roleId, msgs) ->
                        val s = sum(msgs)
                        val r = Roles.byId(roleId)
                        Text("${r.emoji} ${r.name}", fontWeight = FontWeight.Medium)
                        Text(
                            "Input ${fmtK(s.input)} · Output ${fmtK(s.output)} · Cache ${fmtK(s.cached)}" + (s.cost?.let { " · ${fmtCost(it)}" } ?: ""),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (conv.summary != null) {
                    HorizontalDivider()
                    Text("Hemat token: ${conv.summarizedUpTo} pesan awal sudah dirangkum.", fontSize = 12.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}

@Composable
private fun ImageViewer(vm: MainViewModel, path: String, onDismiss: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Column(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { } } // tahan sentuhan agar tidak tembus ke chat
    ) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)).clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Close, "Tutup", tint = Color.White) }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            LocalImage(
                path,
                Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                maxPx = 2400, keepRatio = false,
            )
        }
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ViewerButton("⬇  Unduh", Modifier.weight(1f)) { vm.downloadImage(path) }
            val ctx = LocalContext.current
            ViewerButton("↗  Bagikan", Modifier.weight(1f)) { shareFile(ctx, path) }
        }
    }
}

@Composable
private fun ViewerButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(50.dp).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.15f))
            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontWeight = FontWeight.SemiBold) }
}

private fun shareFile(ctx: android.content.Context, path: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", File(path))
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = Files.mimeOf(path)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(intent, "Bagikan"))
}


/** Pisahkan blok ```choices dari jawaban: kembalikan (teks tanpa blok, daftar pilihan). */
private fun splitChoices(content: String): Pair<String, List<String>> {
    val re = Regex("```choices\\s*\\n([\\s\\S]*?)```")
    val m = re.find(content) ?: run {
        val open = content.indexOf("```choices")
        return (if (open >= 0) content.substring(0, open).trimEnd() else content) to emptyList()
    }
    val choices = m.groupValues[1].lines()
        .map { it.trim().removePrefix("-").removePrefix("•").trim().replace(Regex("^\\d+[.)]\\s*"), "") }
        .filter { it.isNotEmpty() }.take(6)
    return content.replace(m.value, "").trimEnd() to choices
}

private fun webRefs(c: Conversation): List<ModelRef> = c.git?.let { listOf(ModelRef(it.providerId,it.modelId)) }
    ?: c.members.flatMap { listOfNotNull(it.model,it.fallback) }.distinct()

private fun webState(vm: MainViewModel,c: Conversation): String {
    if (!c.webSearch) return "Mati"
    val routes = webRefs(c).map { NativeWeb.route(vm.store.provider(it.providerId),it.modelId) }
    val enabled = routes.count { it.enabled(c) && (c.git == null || it != NativeWeb.SONAR) }
    return when {
        enabled == 0 && routes.any { it == NativeWeb.OPENAI || it == NativeWeb.XAI } -> "API belum aktif"
        enabled == 0 && c.git != null && NativeWeb.SONAR in routes -> "Sonar tidak aktif di GitHub"
        enabled == 0 -> "Belum didukung di Lumi"
        enabled < routes.size -> "Sebagian model"
        c.git != null -> "Minta izin"
        else -> "Bawaan"
    }
}
