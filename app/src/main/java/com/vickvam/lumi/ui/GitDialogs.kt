package com.vickvam.lumi.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vickvam.lumi.core.GitApprovals
import com.vickvam.lumi.core.GitPolicy
import com.vickvam.lumi.data.Conversation
import com.vickvam.lumi.data.GitTarget

internal fun gitMode(mode: String) = when(mode) {
    "auto" -> "Otomatis"
    "ask" -> "Minta izin"
    else -> "Baca saja"
}

@Composable
internal fun GitDialogs(vm: MainViewModel, conv: Conversation, configure: Boolean, close: () -> Unit) {
    val pending by GitApprovals.requests.collectAsState()
    val request = pending[conv.id]
    val settings by vm.store.settings.collectAsState()
    val running by vm.running.collectAsState()
    val login = settings.githubLogin
    if (request != null) {
        key(request) {
            val isSearch = request.description.startsWith("Pencarian web · ")
            AlertDialog(
                onDismissRequest = { request.decision.complete(false) },
                title = { Text(if (isSearch) "Izinkan pencarian?" else "Izinkan aksi GitHub?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(if (isSearch) "Hanya kueri di bawah yang dikirim untuk pencarian. Periksa data pribadi dan rahasia. Biaya provider bisa berlaku." else "Periksa target dan semua perubahan. Push dapat memicu workflow dan publikasi.", fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        Text(request.description, fontSize = 13.sp)
                    }
                },
                confirmButton = { Button(onClick = { request.decision.complete(true) }) { Text("Izinkan sekali") } },
                dismissButton = { TextButton(onClick = { request.decision.complete(false) }) { Text("Tolak") } }
            )
        }
    } else if (configure) {
        val current = conv.git
        val lead = conv.members.firstOrNull { it.roleId == "conductor" && it.model != null }
            ?: conv.members.firstOrNull { it.model != null }
        val model = lead?.model
        val provider = vm.store.provider(model?.providerId)
        var repo by remember { mutableStateOf(current?.repo ?: conv.repo.orEmpty()) }
        var branch by remember { mutableStateOf(current?.branch ?: "main") }
        var mode by remember { mutableStateOf(current?.mode ?: "read") }
        val name = repo.trim().removePrefix("https://github.com/").trimEnd('/').removeSuffix(".git")
        val valid = GitPolicy.repo(name) && GitPolicy.branch(branch.trim()) && login != null &&
            provider != null && model != null && conv.id !in running
        val uri = LocalUriHandler.current
        AlertDialog(onDismissRequest = close, title = { Text("GitHub di chat") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (login == null) Text("Masuk ke GitHub di Pengaturan terlebih dahulu.", color = MaterialTheme.colorScheme.error)
                    else Text("@$login", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(repo, { repo = it }, singleLine = true, label = { Text("pemilik/repo atau URL") })
                    OutlinedTextField(branch, { branch = it }, singleLine = true, label = { Text("Branch aktif") })
                    if (GitPolicy.repo(name)) TextButton(onClick = { uri.openUri("https://github.com/$name") }) { Text("Buka $name") }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("read","ask","auto").forEach { value ->
                            FilterChip(mode == value, { mode = value }, label = { Text(gitMode(value), fontSize = 11.sp) })
                        }
                    }
                    Text(when(mode) {
                        "auto" -> "Push otomatis hanya di branch lumi/ selain branch utama. Push bisa memicu Actions. Penghapusan, perubahan workflow dan aksi lain selalu meminta izin."
                        "ask" -> "Lumi meminta izin sebelum setiap perubahan."
                        else -> "AI dapat membaca repo. Semua perubahan diblokir."
                    }, fontSize = 13.sp)
                    Text("Data file dan log dikirim ke ${provider?.name} · ${vm.store.modelLabel(model)}. Gunakan hanya jika diizinkan. Mode ini memakai satu model, tanpa skill otomatis. Pencarian bawaan memerlukan izin per kueri. Sonar tidak tersedia dalam mode GitHub. Lampiran hanya untuk unggah rilis.", fontSize = 13.sp)
                    Text("Contoh: Periksa build terakhir dan cari penyebab kegagalannya.", fontSize = 12.sp)
                    if (current != null) TextButton(onClick = {
                        vm.store.editConversation(conv.id,true) { it.copy(git = null) }
                        close()
                    }, enabled = conv.id !in running) { Text("Lepaskan dari chat", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { Button(enabled = valid, onClick = {
                val next = GitTarget(name,branch.trim(),mode,login!!,provider!!.id,model!!.modelId)
                val same = current != null && current.copy(mode = mode,session = next.session) == next
                vm.store.editConversation(conv.id,true) { it.copy(git = if (same) current!!.copy(mode = mode) else next) }
                close()
            }) { Text("Hubungkan") } },
            dismissButton = { TextButton(onClick = close) { Text("Batal") } })
    }
}
