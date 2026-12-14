package com.vickvam.lumi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vickvam.lumi.BuildConfig
import com.vickvam.lumi.core.Files
import com.vickvam.lumi.core.SkillInstaller
import com.vickvam.lumi.data.Provider
import com.vickvam.lumi.data.Skill

// ======================================================================
// Provider
// ======================================================================

@Composable
fun ProvidersScreen(vm: MainViewModel, onBack: () -> Unit) {
    val providers by vm.store.providers.collectAsState()
    val models by vm.store.models.collectAsState()
    val busy by vm.busy.collectAsState()
    val status by vm.status.collectAsState()
    val welcome by vm.welcomePlan.collectAsState()
    val loggingIn by vm.planLoginPending.collectAsState()
    val uri = LocalUriHandler.current
    val connecting = "plan" in busy
    val openLogin: (String) -> Unit = { uri.openUri(it) }
    if (welcome) {
        val dismiss = {
            vm.store.secure.put("plan_welcome", "yes")
            vm.welcomePlan.value = false
        }
        AlertDialog(onDismissRequest = dismiss, title = { Text("Paket ChatGPT terhubung") },
            text = { Text("Permintaan dengan model ini memakai kuota paket ChatGPT. Kelola penggunaan di pengaturan ChatGPT.") },
            confirmButton = { TextButton(onClick = dismiss) { Text("Mengerti") } })
    }
    var editing by remember { mutableStateOf<Provider?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Provider?>(null) }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { GradientHeader("Provider", onBack = onBack) },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }, containerColor = MaterialTheme.colorScheme.primary) {
                Icon(Icons.Filled.Add, "Tambah")
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Semua provider yang kompatibel dengan format OpenAI bisa dipakai. API key disimpan terenkripsi di HP dan tidak pernah di-push ke GitHub.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("ChatGPT Subscription", fontWeight = FontWeight.SemiBold)
                        Text("Gunakan kuota paket ChatGPT yang memenuhi syarat tanpa API key. Setelah login di browser, kembali ke Lumi.", fontSize = 13.sp)
                        if (connecting) {
                            CircularProgressIndicator(Modifier.size(18.dp))
                            if (loggingIn) TextButton(onClick = { vm.cancelPlanLogin() }) { Text("Batalkan login") }
                        } else {
                            Button(onClick = { vm.connectPlan(null, openLogin) }) { Text("Continue with ChatGPT") }
                        }
                        TextButton(onClick = { uri.openUri("https://chatgpt.com/settings/usage") }) { Text("Kelola penggunaan") }
                        status["plan"]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            items(providers, key = { it.id }) { p ->
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(if (p.isPlan) "Kuota ChatGPT" else p.baseUrl, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val list = models[p.id].orEmpty()
                        Text(
                            if (list.isEmpty()) "Model belum diambil" else
                                "${list.size} model · ${list.count { it.supportsReasoning == true }} mendukung effort · ${list.count { it.outputImage }} bisa membuat gambar",
                            fontSize = 12.sp,
                        )
                        if (p.isPlan) status["models_${p.id}"]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (p.isPlan) {
                            TextButton(enabled = !connecting, onClick = { vm.connectPlan(p, openLogin) }) { Text("Masuk kembali") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if ("models_${p.id}" in busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else TextButton(onClick = { vm.refreshModels(p.id) }) { Text("Ambil model") }
                            if (!p.isPlan) TextButton(onClick = { editing = p }) { Text("Edit") }
                            TextButton(enabled = !p.isPlan || !connecting, onClick = { deleting = p }) { Text(if (p.isPlan) "Keluar" else "Hapus", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }

    if (adding || editing != null) {
        ProviderDialog(editing, onDismiss = { adding = false; editing = null }) { p, key ->
            vm.saveProvider(p, key)
            adding = false; editing = null
        }
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus ${p.name}?") },
            text = { Text(if (p.isPlan) "Keluar dari ChatGPT dan hapus sesi serta daftar model dari HP?" else "API key dan daftar model provider ini akan dihapus dari HP.") },
            confirmButton = { TextButton(onClick = { if (p.isPlan) vm.disconnectPlan(p) else vm.store.deleteProvider(p.id); deleting = null }) { Text("Hapus", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Batal") } },
        )
    }
}

@Composable
private fun ProviderDialog(existing: Provider?, onDismiss: () -> Unit, onSave: (Provider, String?) -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.baseUrl ?: "") }
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Tambah provider" else "Edit provider") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = url.contains("openrouter"), onClick = {
                            name = "OpenRouter"; url = "https://openrouter.ai/api/v1"
                        }, label = { Text("OpenRouter") })
                        FilterChip(selected = false, onClick = { name = "SinarCloud"; url = "" }, label = { Text("SinarCloud") })
                        FilterChip(selected = false, onClick = { name = ""; url = "" }, label = { Text("Lainnya") })
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Nama") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    url, { url = it.trim() }, label = { Text("Base URL (mis. https://…/v1)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    key, { key = it.trim() },
                    label = { Text(if (existing == null) "API key" else "API key baru (kosongkan jika tetap)") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Base URL adalah alamat API yang kompatibel OpenAI, biasanya diakhiri /v1. Lihat dashboard provider kamu.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && url.startsWith("http") && (existing != null || key.isNotBlank()),
                onClick = {
                    val p = (existing ?: Provider(name = name, baseUrl = url)).copy(name = name.trim(), baseUrl = url.trimEnd('/'))
                    onSave(p, key.ifBlank { null })
                },
            ) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

// ======================================================================
// Skill
// ======================================================================

@Composable
fun SkillsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val skills by vm.store.skills.collectAsState()
    val busy by vm.busy.collectAsState()
    var url by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<Skill?>(null) }
    val installing = "skill_install" in busy

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { GradientHeader("Skill & plugin", onBack = onBack) }) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            url, { url = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text("URL GitHub skill") }, placeholder = { Text("https://github.com/pemilik/repo") },
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { vm.installSkill(url) }, enabled = url.isNotBlank() && !installing) {
                                Text(if (installing) "Memasang…" else "Pasang")
                            }
                        }
                        Text(
                            "Skill berformat SKILL.md. Skill bertanda ⚙️ membawa workflow dan dijalankan di GitHub Actions " +
                                "(perlu login GitHub), jadi tetap jalan walaupun HP/laptop mati.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(skills, key = { it.id }) { s ->
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s.name + if (s.workflow != null) "  ⚙️ GitHub Actions" else "", fontWeight = FontWeight.SemiBold)
                        if (s.description.isNotBlank()) Text(s.description, fontSize = 12.sp, maxLines = 4, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(s.sourceUrl, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                        Row {
                            TextButton(onClick = { viewing = s }) { Text("Lihat isi") }
                            TextButton(onClick = { vm.installSkill(s.sourceUrl) }) { Text("Perbarui") }
                            TextButton(onClick = { vm.store.deleteSkill(s.id) }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    val choice by vm.skillChoice.collectAsState()
    choice?.let { ch ->
        val picked = remember(ch) { androidx.compose.runtime.mutableStateListOf(ch.candidates.first()) }
        AlertDialog(
            onDismissRequest = { vm.confirmSkills(emptyList()) },
            title = { Text("Pilih skill") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Repo ini berisi ${ch.candidates.size} skill. Pilih yang ingin dipasang:", fontSize = 13.sp)
                    ch.candidates.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(
                                checked = c in picked,
                                onCheckedChange = { on -> if (on) picked.add(c) else picked.remove(c) },
                            )
                            Column {
                                Text(c.name, fontWeight = FontWeight.Medium)
                                Text(c.dir, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.confirmSkills(picked.toList()) }, enabled = picked.isNotEmpty()) { Text("Pasang (${picked.size})") } },
            dismissButton = { TextButton(onClick = { vm.confirmSkills(emptyList()) }) { Text("Batal") } },
        )
    }

    viewing?.let { s ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(s.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(s.body, fontSize = 12.sp) }
                    s.workflow?.let {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("Workflow GitHub Actions:", fontWeight = FontWeight.SemiBold)
                        SelectionContainer { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("Tutup") } },
        )
    }
}

// ======================================================================
// Pengaturan
// ======================================================================

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.store.settings.collectAsState()
    val login by vm.login.collectAsState()
    var pickSummarizer by remember { mutableStateOf(false) }
    var clientId by remember { mutableStateOf(settings.githubClientId) }
    var storage by remember { mutableStateOf(vm.store.storageBytes()) }
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { GradientHeader("Pengaturan", onBack = onBack) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tampilan", fontWeight = FontWeight.SemiBold)
                    SegmentedPicker(
                        listOf("system" to "Otomatis", "light" to "☀️ Terang", "dark" to "🌙 Gelap"),
                        selected = settings.theme, onSelect = { k -> vm.store.updateSettings { it.copy(theme = k) } },
                    )
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hemat token", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Saat percakapan memakai ±65% konteks model, pesan lama dirangkum otomatis (seperti sesi baru, tanpa membuka sesi baru). " +
                            "Pilih model murah khusus untuk merangkum.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { pickSummarizer = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Model perangkum: " + (settings.summarizer?.let { vm.store.modelLabel(it) } ?: "sama dengan model percakapan"))
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("GitHub", fontWeight = FontWeight.SemiBold)
                    if (settings.githubLogin != null) {
                        Text("✅ Masuk sebagai ${settings.githubLogin}")
                        Text(
                            "Hubungkan repo lewat menu ⋮ di chat. Jika akses privat belum diberikan, keluar lalu pilih Masuk termasuk repo privat.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { vm.logout() }) { Text("Keluar", color = MaterialTheme.colorScheme.error) }
                    } else {
                        if (BuildConfig.GITHUB_CLIENT_ID.isBlank() || settings.githubClientId.isNotBlank()) {
                            OutlinedTextField(
                                clientId, { clientId = it.trim(); vm.store.updateSettings { s -> s.copy(githubClientId = clientId) } },
                                label = { Text("Client ID OAuth App") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "Cara membuat (sekali saja): github.com → Settings → Developer settings → OAuth Apps → New OAuth App. " +
                                    "Isi nama \"Lumi Assistant\", Homepage & Callback URL: https://github.com/vickvam/LumiAssistant. " +
                                    "Setelah dibuat, centang \"Enable Device Flow\", lalu salin Client ID ke sini.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { uri.openUri("https://github.com/settings/applications/new") }) { Text("Buka halaman OAuth App") }
                        }
                        Text("Untuk repo privat, izinkan akses repo saat login. Izin ini mencakup baca dan tulis repo yang dapat kamu akses. Kedua pilihan juga meminta izin workflow dan hapus repo.", fontSize = 12.sp)
                        OutlinedButton(onClick = { vm.startLogin(true) }, enabled = !login.busy, modifier = Modifier.fillMaxWidth()) {
                            Text("Masuk termasuk repo privat")
                        }
                        Button(onClick = { vm.startLogin() }, enabled = !login.busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (login.busy) "Menunggu persetujuan…" else "Masuk dengan GitHub")
                        }
                        login.error?.let { Text("⚠️ $it", color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Penyimpanan", fontWeight = FontWeight.SemiBold)
                    Text("Lampiran & gambar di HP: ${Files.humanSize(storage)}", fontSize = 13.sp)
                    Text(
                        "Gambar dan file hasil AI tidak otomatis terunduh. Saat kamu menekan Unduh, file disimpan ke /Download/LumiAssistant.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { vm.clearCache(); storage = vm.store.storageBytes() }) { Text("Bersihkan cache") }
                }
            }

            Text(
                "Lumi Assistant v${BuildConfig.VERSION_NAME}",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }

    if (pickSummarizer) {
        ModelPickerDialog(vm, "Model perangkum", allowNone = true, onPick = { ref ->
            vm.store.updateSettings { it.copy(summarizer = ref) }; pickSummarizer = false
        }, onDismiss = { pickSummarizer = false })
    }

    login.code?.let { code ->
        AlertDialog(
            onDismissRequest = { vm.cancelLogin() },
            title = { Text("Masuk dengan GitHub") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("1. Salin kode ini")
                    Text(code.userCode, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                    Text("2. Buka GitHub, tempel kode, lalu tekan Authorize. Lumi akan otomatis masuk.", fontSize = 13.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                        Text("Menunggu persetujuan…", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(code.userCode))
                    uri.openUri(code.verificationUri)
                }) { Text("Salin & buka GitHub") }
            },
            dismissButton = { TextButton(onClick = { vm.cancelLogin() }) { Text("Batal") } },
        )
    }
}
