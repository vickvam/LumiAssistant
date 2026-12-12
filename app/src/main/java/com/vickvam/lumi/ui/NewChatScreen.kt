package com.vickvam.lumi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vickvam.lumi.core.Roles
import com.vickvam.lumi.data.TeamMember
import com.vickvam.lumi.data.newId

private data class PickTarget(val memberId: String, val fallback: Boolean)

@Composable
fun NewChatScreen(vm: MainViewModel, onBack: () -> Unit, onCreated: (String) -> Unit) {
    val settings by vm.store.settings.collectAsState()
    val presets by vm.store.presets.collectAsState()
    val skills by vm.store.skills.collectAsState()
    vm.store.models.collectAsState().value // agar label model ikut diperbarui

    var mode by remember { mutableStateOf("solo") }
    var solo by remember { mutableStateOf(TeamMember(roleId = "solo", model = settings.lastSoloModel)) }
    val team = remember {
        mutableStateListOf(
            TeamMember(roleId = "conductor"),
            TeamMember(roleId = "forge"),
            TeamMember(roleId = "lens"),
        )
    }
    val selectedSkills = remember { mutableStateListOf<String>().apply { addAll(skills.filter { it.activeByDefault }.map { it.id }) } }
    var pick by remember { mutableStateOf<PickTarget?>(null) }
    var presetMenu by remember { mutableStateOf(false) }
    var savePresetDialog by remember { mutableStateOf(false) }

    fun updateMember(id: String, f: (TeamMember) -> TeamMember) {
        if (solo.id == id) solo = f(solo)
        val i = team.indexOfFirst { it.id == id }
        if (i >= 0) team[i] = f(team[i])
    }

    Scaffold(topBar = { GradientHeader("Percakapan baru", onBack = onBack) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ModeCard("✨", "Solo", "1 model", mode == "solo", Modifier.weight(1f)) { mode = "solo" }
                ModeCard("👥", "Team", "2–10 model", mode == "team", Modifier.weight(1f)) { mode = "team" }
            }

            if (mode == "solo") {
                SectionCard {
                    MemberEditor(vm, solo, showRole = false, onPickModel = { pick = PickTarget(solo.id, false) },
                        onPickFallback = { pick = PickTarget(solo.id, true) }, onChange = { solo = it }, onRemove = null)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Anggota tim (${team.size}/10)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { presetMenu = true }) { Text("Preset ▾") }
                        DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                            if (presets.isEmpty()) DropdownMenuItem(text = { Text("Belum ada preset") }, onClick = { presetMenu = false })
                            presets.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text("${p.name} (${p.members.size})") },
                                    onClick = {
                                        team.clear(); team.addAll(p.members.map { it.copy(id = newId()) }); presetMenu = false
                                    },
                                    trailingIcon = {
                                        TextButton(onClick = { vm.store.deletePreset(p.id) }) { Text("Hapus", fontSize = 12.sp) }
                                    },
                                )
                            }
                        }
                    }
                    TextButton(onClick = { savePresetDialog = true }) { Text("Simpan preset") }
                }
                Text(
                    "Conductor membagi tugas ke anggota lain lalu menyatukan hasilnya. Semua jawaban anggota tampil di chat.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                team.forEach { m ->
                    SectionCard {
                        MemberEditor(
                            vm, m, showRole = true,
                            onPickModel = { pick = PickTarget(m.id, false) },
                            onPickFallback = { pick = PickTarget(m.id, true) },
                            onChange = { nm -> updateMember(m.id) { nm } },
                            onRemove = if (team.size > 2) ({ team.removeAll { it.id == m.id }; Unit }) else null,
                        )
                    }
                }
                if (team.size < 10) {
                    OutlinedButton(onClick = {
                        val used = team.map { it.roleId }.toSet()
                        val next = Roles.ALL.firstOrNull { it.id !in used } ?: Roles.ALL[1]
                        team.add(TeamMember(roleId = next.id, model = team.lastOrNull()?.model))
                    }, modifier = Modifier.fillMaxWidth()) { Text("+ Tambah anggota") }
                }
            }

            if (skills.isNotEmpty()) {
                Text("Skill untuk percakapan ini", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    skills.forEach { s ->
                        FilterChip(
                            selected = s.id in selectedSkills,
                            onClick = { if (s.id in selectedSkills) selectedSkills.remove(s.id) else selectedSkills.add(s.id) },
                            label = { Text(s.name + if (s.workflow != null) " ⚙️" else "") },
                        )
                    }
                }
            }

            val ready = if (mode == "solo") solo.model != null else team.size >= 2 && team.all { it.model != null }
            Button(
                onClick = {
                    val members = if (mode == "solo") listOf(solo) else team.toList()
                    onCreated(vm.createConversation(mode, members, selectedSkills.toList()))
                },
                enabled = ready,
                modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
            ) { Text(if (ready) "Mulai percakapan" else "Pilih model untuk semua anggota dulu") }
        }
    }

    pick?.let { t ->
        ModelPickerDialog(
            vm, if (t.fallback) "Model cadangan" else "Pilih model", allowNone = t.fallback,
            onPick = { ref ->
                updateMember(t.memberId) { if (t.fallback) it.copy(fallback = ref) else it.copy(model = ref, effort = "default") }
                if (!t.fallback) vm.probeEffort(ref)
                pick = null
            },
            onDismiss = { pick = null },
        )
    }

    if (savePresetDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { savePresetDialog = false },
            title = { Text("Simpan preset tim") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Nama preset, mis. Tim Coding") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.savePreset(name.trim(), team.toList()); savePresetDialog = false }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { savePresetDialog = false }) { Text("Batal") } },
        )
    }
}

@Composable
private fun ModeCard(emoji: String, title: String, sub: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    Column(
        modifier.height(76.dp).clip(shape)
            .then(
                if (selected) Modifier.background(LumiColors.gradientH)
                else Modifier.background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val color = if (selected) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onSurface
        Text("$emoji $title", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = color)
        Text(sub, fontSize = 12.sp, color = color.copy(alpha = 0.8f))
    }
}

@Composable
private fun MemberEditor(
    vm: MainViewModel,
    m: TeamMember,
    showRole: Boolean,
    onPickModel: () -> Unit,
    onPickFallback: () -> Unit,
    onChange: (TeamMember) -> Unit,
    onRemove: (() -> Unit)?,
) {
    var roleMenu by remember { mutableStateOf(false) }
    var editPrompt by remember { mutableStateOf(false) }
    val role = Roles.byId(m.roleId)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showRole) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { roleMenu = true }) {
                        Text("${role.emoji} ${role.name} ▾", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    }
                    DropdownMenu(expanded = roleMenu, onDismissRequest = { roleMenu = false }) {
                        Roles.ALL.forEach { r ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("${r.emoji} ${r.name}", fontWeight = FontWeight.Medium)
                                        Text(r.tagline, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                                onClick = { onChange(m.copy(roleId = r.id, customPrompt = null)); roleMenu = false },
                            )
                        }
                    }
                }
                if (onRemove != null) TextButton(onClick = onRemove) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
            }
            Text(role.tagline, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val info = vm.store.model(m.model)
        Text("Model", style = MaterialTheme.typography.labelMedium)
        OutlinedButton(onClick = onPickModel, modifier = Modifier.fillMaxWidth()) {
            Text(vm.store.modelLabel(m.model), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        info?.let { ModelBadges(it) }
        val busy by vm.busy.collectAsState()
        val checking = m.model?.let { "probe_${it.providerId}_${it.modelId}" in busy } == true
        EffortSelector(info, m.effort, checking) { onChange(m.copy(effort = it)) }
        Text("Model cadangan (jika model utama gagal)", style = MaterialTheme.typography.labelMedium)
        OutlinedButton(onClick = onPickFallback, modifier = Modifier.fillMaxWidth()) {
            Text(if (m.fallback == null) "Tidak ada" else vm.store.modelLabel(m.fallback), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showRole) {
            TextButton(onClick = { editPrompt = !editPrompt }) { Text(if (editPrompt) "Tutup instruksi role" else "Ubah instruksi role") }
            if (editPrompt) {
                OutlinedTextField(
                    value = m.customPrompt ?: role.prompt,
                    onValueChange = { onChange(m.copy(customPrompt = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    textStyle = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.size(2.dp))
    }
}
