package com.vickvam.lumi.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vickvam.lumi.BuildConfig
import com.vickvam.lumi.LumiApp
import com.vickvam.lumi.api.DeviceCode
import com.vickvam.lumi.api.PlanAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.vickvam.lumi.api.GitHubClient
import com.vickvam.lumi.api.LlmClient
import com.vickvam.lumi.api.RepoFile
import com.vickvam.lumi.core.Files
import com.vickvam.lumi.core.ProjectParser
import com.vickvam.lumi.core.SkillInstaller
import com.vickvam.lumi.data.Attachment
import com.vickvam.lumi.data.Conversation
import com.vickvam.lumi.data.Message
import com.vickvam.lumi.data.ModelInfo
import com.vickvam.lumi.data.Provider
import com.vickvam.lumi.data.TeamMember
import com.vickvam.lumi.data.TeamPreset
import com.vickvam.lumi.work.WatchJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LoginState(val code: DeviceCode? = null, val busy: Boolean = false, val error: String? = null)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val lumi = app as LumiApp
    val store = lumi.store
    private val engine = lumi.engine

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast = _toast.asSharedFlow()

    val running = lumi.runs.running

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    /** Kunci aksi yang sedang berjalan (push, unduh, dll) untuk indikator loading. */
    val busy = _busy.asStateFlow()

    private val _login = MutableStateFlow(LoginState())
    val login = _login.asStateFlow()

    private var loginJob: Job? = null

    fun toast(msg: String) { _toast.tryEmit(msg) }

    /** Percakapan yang diminta dibuka dari notifikasi. */
    val openRequest = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { lumi.runs.errors.collect { toast(it) } }
    }

    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Hasil terakhir tiap aksi (ditampilkan langsung di kartu, bukan hanya Toast). */
    val status = _status.asStateFlow()
    fun setStatus(key: String, text: String) = _status.update { it + (key to text) }

    private fun action(key: String, block: suspend () -> Unit) {
        if (key in _busy.value) return
        _busy.update { it + key }
        _status.update { it - key }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setStatus(key, "⚠️ " + (e.message ?: "Terjadi kesalahan"))
                toast(e.message ?: "Terjadi kesalahan")
            } finally {
                _busy.update { it - key }
            }
        }
    }

    // ---------------- Provider ----------------
    private var planJob: Job? = null
    val welcomePlan = MutableStateFlow(false)
    val planLoginPending = MutableStateFlow(false)

    fun connectPlan(existing: Provider?, open: (String) -> Unit) = action("plan") {
        planLoginPending.value = true
        planJob = kotlinx.coroutines.currentCoroutineContext()[Job]
        try {
            val provider = PlanAuth.login(existing, open)
            store.upsertProvider(provider, null)
            if (store.secure.get("plan_welcome") == null) welcomePlan.value = true
            refreshModels(provider.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: org.json.JSONException) {
            error("Respons login OpenAI tidak valid. Coba masuk kembali.")
        } catch (_: java.security.GeneralSecurityException) {
            error("Verifikasi login OpenAI gagal.")
        } finally {
            planJob = null
            planLoginPending.value = false
        }
    }

    fun cancelPlanLogin() { planJob?.cancel() }

    fun disconnectPlan(p: Provider) = action("plan") {
        try {
            withContext(Dispatchers.IO) { PlanAuth.logout(p.id) }
        } catch (_: Exception) {
            error("Sesi lokal dihapus. Periksa dan putuskan koneksi Lumi di pengaturan ChatGPT.")
        } finally {
            store.deleteProvider(p.id)
        }
    }

    fun saveProvider(p: Provider, key: String?) {
        store.upsertProvider(p, key)
        refreshModels(p.id)
    }

    fun refreshModels(providerId: String) = action("models_$providerId") {
        val p = store.provider(providerId) ?: return@action
        val list = LlmClient.fetchModels(p, store.apiKey(p.id))
        if (store.provider(p.id) != null) store.setModels(p.id, list)
        toast("${p.name}: ${list.size} model ditemukan")
    }

    // ---------------- Percakapan ----------------
    fun createConversation(mode: String, members: List<TeamMember>, skills: List<String>): String {
        val c = Conversation(mode = mode, members = members, activeSkills = skills)
        store.upsertConversation(c)
        if (mode == "solo") store.updateSettings { it.copy(lastSoloModel = members.firstOrNull()?.model) }
        return c.id
    }

    suspend fun importAttachments(uris: List<Uri>): List<Attachment> = uris.mapNotNull { uri ->
        try {
            Files.importUri(getApplication<Application>(), uri, store.mediaDir())
        } catch (e: Exception) {
            toast("Gagal membaca file: ${e.message}"); null
        }
    }

    private fun isBinary(a: Attachment) = !a.isImage && !a.isText && !a.isPdf

    private fun actionSkill(conv: Conversation) =
        store.skills.value.firstOrNull { it.id in conv.activeSkills && it.workflow != null }

    /** Peringatan/info lampiran (tanpa memblokir). "⚠️" = peringatan, "⚙️"/"ℹ️" = info. */
    fun attachmentWarnings(conv: Conversation, atts: List<Attachment>): List<String> {
        val warnings = mutableListOf<String>()
        val infos: List<Pair<String, ModelInfo?>> = conv.members.map { store.modelLabel(it.model) to store.model(it.model) }
        if (atts.any { it.isImage }) {
            infos.filter { it.second?.inputImage == false }.forEach { warnings += "⚠️ ${it.first} tidak bisa membaca gambar." }
        }
        val textChars = atts.filter { it.isText }.sumOf { it.size }
        infos.forEach { (label, info) ->
            val ctx = info?.contextLength ?: return@forEach
            if (textChars / 3.5 > ctx * 0.5) warnings += "⚠️ File terlalu besar untuk $label (konteks ${ctx / 1000}k token), akan dipotong otomatis."
        }
        if (atts.any { isBinary(it) }) {
            val skill = actionSkill(conv)
            warnings += when {
                skill == null -> "⚠️ File ini tidak bisa dibaca model langsung. Tambahkan skill seperti rea di menu ⋮ → Skill percakapan."
                store.githubToken == null -> "⚠️ Login GitHub dulu di Pengaturan supaya ${skill.name} bisa menganalisis file ini."
                else -> "⚙️ ${skill.name} akan menganalisis file ini di GitHub otomatis setelah dikirim."
            }
        }
        if (atts.any { it.isPdf } && conv.members.any { store.provider(it.model?.providerId)?.let { p -> !LlmClient.isOpenRouter(p) } == true }) {
            warnings += "⚠️ PDF hanya dikirim langsung untuk provider OpenRouter."
        }
        return warnings.distinct()
    }

    fun send(convId: String, text: String, attachments: List<Attachment>) {
        if (convId in running.value) return
        val conv = store.conversation(convId) ?: return
        if (text.isBlank() && attachments.isEmpty()) return
        val userMsg = Message(role = "user", gitSession = conv.git?.session, content = text.trim(), attachments = attachments)
        val title = if (conv.messages.isEmpty()) {
            (text.trim().split(Regex("\\s+")).take(4).joinToString(" ").take(32).ifBlank { null } ?: attachments.firstOrNull()?.name ?: "Percakapan baru")
        } else conv.title
        store.editConversation(convId, persist = true) {
            it.copy(messages = it.messages + userMsg, title = title, updatedAt = System.currentTimeMillis())
        }
        // File biner + skill GitHub aktif: langsung jalankan skill di GitHub Actions.
        val skill = actionSkill(conv)
        if (conv.git == null && skill != null && store.githubToken != null && attachments.any { isBinary(it) }) {
            runSkill(convId, userMsg.id, skill.id)
        }
        runEngine(convId)
    }

    /** Minta AI menjelaskan hasil skill yang baru masuk. */
    fun continueConversation(convId: String) = runEngine(convId)

    private fun runEngine(convId: String) = lumi.runs.run(convId)

    /** Ulangi giliran terakhir (hapus jawaban yang gagal, kirim ulang). */
    fun retry(convId: String) {
        if (convId in running.value) return
        val conv = store.conversation(convId) ?: return
        val lastUser = conv.messages.indexOfLast { it.role == "user" }
        if (lastUser < 0) return
        store.editConversation(convId, persist = true) { it.copy(messages = it.messages.take(lastUser + 1)) }
        runEngine(convId)
    }

    /** Cek dukungan effort untuk model yang belum diketahui (provider selain OpenRouter). */
    fun probeEffort(ref: com.vickvam.lumi.data.ModelRef?) {
        if (ref == null) return
        val info = store.model(ref) ?: return
        if (info.supportsReasoning != null) return
        action("probe_${ref.providerId}_${ref.modelId}") {
            val p = store.provider(ref.providerId) ?: return@action
            val ok = LlmClient.probeReasoning(p, store.apiKey(p.id), ref.modelId)
            val list = store.models.value[p.id].orEmpty().map { if (it.id == ref.modelId) it.copy(supportsReasoning = ok) else it }
            store.setModels(p.id, list)
        }
    }

    fun stop(convId: String) = lumi.runs.stop(convId)

    fun renameConversation(convId: String, title: String) =
        store.editConversation(convId, persist = true) { it.copy(title = title) }

    fun setActiveSkills(convId: String, ids: List<String>) =
        store.editConversation(convId, persist = true) { it.copy(activeSkills = ids) }

    fun deleteConversation(convId: String, deleteRepo: Boolean) = action("delete_$convId") {
        stop(convId)
        val conv = store.conversation(convId) ?: return@action
        val repo = conv.repo
        if (deleteRepo && repo != null) {
            val token = store.githubToken ?: throw IllegalStateException("Login GitHub dulu untuk menghapus repo.")
            GitHubClient.deleteRepo(token, repo)
            toast("Repo $repo dihapus")
        }
        store.deleteConversation(convId)
    }

    // ---------------- Unduhan (hanya saat user menekan) ----------------
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun downloadImage(path: String) = action("dl_$path") {
        val f = File(path)
        val saved = Files.saveToDownloads(getApplication<Application>(), f, "Lumi_${stamp()}.${f.extension.ifEmpty { "png" }}")
        toast("Tersimpan di $saved")
    }

    fun downloadAttachment(a: Attachment) = action("dl_${a.path}") {
        val saved = Files.saveToDownloads(getApplication<Application>(), File(a.path), a.name, a.mime)
        toast("Tersimpan di $saved")
    }

    fun downloadProjectZip(convId: String, msgId: String) = action("zip_$msgId") {
        val conv = store.conversation(convId) ?: return@action
        val files = engine.projectFiles(conv, msgId)
        val tmp = File(getApplication<Application>().cacheDir, "proyek_${stamp()}.zip")
        Files.zip(files.map { it.first to it.second.toByteArray() }, tmp)
        val saved = Files.saveToDownloads(getApplication<Application>(), tmp, "${ProjectParser.slug(conv.title)}_${stamp()}.zip", "application/zip")
        tmp.delete()
        setStatus("zip_$msgId", "✅ Tersimpan di $saved")
        toast("Tersimpan di $saved")
    }

    fun downloadApk(convId: String, msgId: String) = action("apk_$msgId") {
        val msg = store.conversation(convId)?.messages?.firstOrNull { it.id == msgId } ?: return@action
        val url = msg.project?.apkUrl ?: return@action
        val tmp = File(getApplication<Application>().cacheDir, "app_${stamp()}.apk")
        GitHubClient.downloadTo(url, store.githubToken, tmp)
        val name = url.substringAfterLast('/').ifEmpty { "app.apk" }
        val saved = Files.saveToDownloads(getApplication<Application>(), tmp, name, "application/vnd.android.package-archive")
        tmp.delete()
        setStatus("apk_$msgId", "✅ APK tersimpan di $saved")
        toast("APK tersimpan di $saved")
    }

    // ---------------- GitHub: repo per proyek ----------------
    private suspend fun ensureRepo(conv: Conversation): Pair<String, String> {
        check(conv.git == null) { "Gunakan perintah GitHub di chat untuk repo terhubung." }
        val token = store.githubToken ?: throw IllegalStateException("Login GitHub dulu di Pengaturan.")
        conv.repo?.let { return token to it }
        val name = "lumi-${ProjectParser.slug(conv.title)}-${conv.id.take(4)}"
        val repo = GitHubClient.createRepo(token, name, "Dibuat oleh Lumi Assistant: ${conv.title}")
        store.editConversation(conv.id, persist = true) { it.copy(repo = repo) }
        return token to repo
    }

    fun pushProject(convId: String, msgId: String) = action("push_$msgId") {
        val conv = store.conversation(convId) ?: return@action
        val files = engine.projectFiles(conv, msgId)
        if (files.isEmpty()) throw IllegalStateException("Tidak ada file proyek di pesan ini.")
        if (store.githubToken == null) throw IllegalStateException("Login GitHub dulu di Pengaturan.")
        val (token, repo) = ensureRepo(conv)
        val android = ProjectParser.isAndroid(files)
        val repoFiles = files.map { RepoFile(it.first, it.second.toByteArray()) }.toMutableList()
        if (android) repoFiles += RepoFile(".github/workflows/lumi-build.yml", ProjectParser.ANDROID_WORKFLOW.toByteArray())
        if (files.none { it.first.equals("README.md", true) }) {
            repoFiles += RepoFile("README.md", "# ${conv.title}\n\nProyek ini dibuat dengan Lumi Assistant.\n".toByteArray())
        }
        GitHubClient.pushFiles(token, repo, repoFiles, "Lumi: perbarui proyek (${files.size} file)")
        store.editMessage(convId, msgId) {
            it.copy(project = it.project?.copy(
                repo = repo,
                status = if (android) "⏳ Sedang dibangun di GitHub Actions…" else "✅ Ter-push ke GitHub",
                apkUrl = null,
            ))
        }
        store.persistConversation(convId)
        if (android) lumi.runs.watch(WatchJob(repo, convId, msgId, "build", null, System.currentTimeMillis()))
        setStatus("push_$msgId", "✅ Ter-push ke github.com/$repo")
        toast("Proyek di-push ke $repo")
    }

    fun runSkill(convId: String, msgId: String, skillId: String) = action("skill_$msgId") {
        val conv = store.conversation(convId) ?: return@action
        val msg = conv.messages.firstOrNull { it.id == msgId } ?: return@action
        val skill = store.skills.value.firstOrNull { it.id == skillId } ?: return@action
        val wf = skill.workflow ?: throw IllegalStateException("Skill ini tidak punya workflow GitHub.")
        if (msg.attachments.isEmpty()) throw IllegalStateException("Lampirkan file dulu untuk dianalisis.")
        val (token, repo) = ensureRepo(conv)
        val files = msg.attachments.map { a -> RepoFile("input/${a.name}", File(a.path).readBytes()) } +
            RepoFile(".github/workflows/lumi-skill-${ProjectParser.slug(skill.name)}.yml", wf.toByteArray())
        GitHubClient.pushFiles(token, repo, files, "Lumi: jalankan skill ${skill.name}")
        store.editMessage(convId, msgId) { it.copy(skillRun = "⏳ ${skill.name} berjalan di GitHub Actions…") }
        store.persistConversation(convId)
        lumi.runs.watch(WatchJob(repo, convId, msgId, "skill", skill.name, System.currentTimeMillis()))
        toast("${skill.name} dijalankan di $repo")
    }

    // ---------------- GitHub login ----------------
    fun clientId(): String = store.settings.value.githubClientId.ifBlank { BuildConfig.GITHUB_CLIENT_ID }

    fun startLogin(privateRepos: Boolean = false) {
        val cid = clientId()
        if (cid.isBlank()) {
            _login.value = LoginState(error = "Isi dulu Client ID OAuth App GitHub."); return
        }
        _login.value = LoginState(busy = true)
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            try {
                val code = GitHubClient.startDeviceFlow(cid, privateRepos)
                _login.value = LoginState(code = code, busy = true)
                val token = GitHubClient.pollToken(cid, code)
                val user = GitHubClient.currentUser(token)
                store.githubToken = token
                store.updateSettings { it.copy(githubLogin = user) }
                _login.value = LoginState()
                toast("Masuk sebagai $user")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _login.value = LoginState(error = e.message)
            }
        }
    }

    fun cancelLogin() {
        loginJob?.cancel()
        _login.value = LoginState()
    }

    fun logout() {
        store.githubToken = null
        store.updateSettings { it.copy(githubLogin = null) }
    }

    // ---------------- Skill ----------------
    data class SkillChoice(val url: String, val candidates: List<SkillInstaller.Candidate>)
    val skillChoice = MutableStateFlow<SkillChoice?>(null)

    fun installSkill(url: String) = action("skill_install") {
        val found = SkillInstaller.findCandidates(url.trim(), store.githubToken)
        if (found.size == 1) installChosen(url.trim(), found)
        else skillChoice.value = SkillChoice(url.trim(), found)
    }

    fun confirmSkills(chosen: List<SkillInstaller.Candidate>) {
        val url = skillChoice.value?.url ?: return
        skillChoice.value = null
        if (chosen.isEmpty()) return
        action("skill_install") { installChosen(url, chosen) }
    }

    private suspend fun installChosen(url: String, chosen: List<SkillInstaller.Candidate>) {
        val skills = chosen.map { SkillInstaller.installCandidate(it, store.githubToken, url) }
        skills.forEach { store.saveSkill(it) }
        toast("Terpasang: ${skills.joinToString { it.name }}")
    }

    // ---------------- Preset ----------------
    fun savePreset(name: String, members: List<TeamMember>) {
        store.savePreset(TeamPreset(name = name, members = members))
        toast("Preset \"$name\" disimpan")
    }

    fun clearCache() = action("clear_cache") {
        File(getApplication<Application>().cacheDir.absolutePath).listFiles()?.forEach { it.deleteRecursively() }
        val used = store.conversations.value.flatMap { c ->
            c.messages.flatMap { m -> m.images + m.attachments.map { it.path } }
        }.toSet()
        store.mediaDir().listFiles()?.filter { it.absolutePath !in used }?.forEach { it.delete() }
        toast("Cache dibersihkan")
    }
}
