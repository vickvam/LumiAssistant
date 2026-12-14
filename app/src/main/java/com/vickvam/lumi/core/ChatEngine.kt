package com.vickvam.lumi.core

import com.vickvam.lumi.api.ApiException
import com.vickvam.lumi.api.ChatResult
import com.vickvam.lumi.api.LlmClient
import com.vickvam.lumi.data.AppStore
import com.vickvam.lumi.data.Attachment
import com.vickvam.lumi.data.Conversation
import com.vickvam.lumi.data.LumiJson
import com.vickvam.lumi.data.Message
import com.vickvam.lumi.data.ModelInfo
import com.vickvam.lumi.data.ModelRef
import com.vickvam.lumi.data.MsgKind
import com.vickvam.lumi.data.ProjectState
import com.vickvam.lumi.data.Provider
import com.vickvam.lumi.data.TeamMember
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Mengatur alur percakapan Solo & Team, rangkuman otomatis, dan model cadangan. */
class ChatEngine(private val store: AppStore) {

    private val baseRules = """
Aturan umum:
- Jawab dalam bahasa yang dipakai pengguna (default: Bahasa Indonesia).
- Gunakan Markdown seperlunya.
- Jika kamu membuat proyek atau aplikasi yang terdiri dari file, tulis SETIAP file lengkap dalam blok kode berformat:
```file:path/relatif/NamaFile.ext
(isi file)
```
- Jika kamu menawarkan beberapa pilihan kepada pengguna (mis. "mau lanjut A atau B?"), tulis pilihan itu di akhir jawaban dalam blok:
```choices
Teks pilihan pertama
Teks pilihan kedua
```
  Satu pilihan per baris, singkat (maks 8 kata), ditulis sebagai kalimat yang akan dikirim pengguna. Pilihan akan tampil sebagai tombol.
  Untuk aplikasi Android, sertakan settings.gradle.kts, build.gradle.kts, app/build.gradle.kts, AndroidManifest.xml dan kode sumber agar bisa dibangun otomatis di GitHub Actions (Gradle 8.11, AGP 8.7.3, Kotlin 2.0.21, JDK 17).
""".trim()

    // ------------------------------------------------------------------
    // Konteks percakapan
    // ------------------------------------------------------------------

    private fun relevantHistory(conv: Conversation, upTo: Int, teamFinalOnly: Boolean): List<Message> =
        conv.messages.subList(conv.summarizedUpTo.coerceAtMost(upTo), upTo).filter { m ->
            m.error == null && !m.streaming && when (m.kind) {
                MsgKind.NORMAL, MsgKind.TOOL_RESULT -> true
                MsgKind.FINAL -> true
                MsgKind.MEMBER -> !teamFinalOnly
                else -> false
            } && m.gitSession == null && (m.content.isNotBlank() || m.attachments.isNotEmpty())
        }

    private fun systemPrompt(conv: Conversation, member: TeamMember, extra: String = ""): String {
        val role = Roles.byId(member.roleId)
        val now = java.time.ZonedDateTime.now()
        val sb = StringBuilder()
        sb.append("Tanggal lokal pengguna: ${now.toLocalDate()} (zona ${now.zone.id}, offset ${now.offset}). ")
            .append("Gunakan tanggal ini untuk menafsirkan hari ini, kemarin, dan besok.\n")
        sb.append(member.customPrompt?.takeIf { it.isNotBlank() } ?: role.prompt).append("\n\n").append(baseRules)
        val skills = store.skills.value.filter { it.id in conv.activeSkills }
        if (skills.isNotEmpty()) {
            sb.append("\n\n# Skill aktif\n")
            skills.forEach { s ->
                sb.append("\n## Skill: ${s.name}\n${s.description}\n\n${s.body}\n")
                if (s.workflow != null) {
                    sb.append("\n(Catatan Lumi: skill ini bisa dijalankan di GitHub Actions. Jika pengguna melampirkan file untuk dianalisis, " +
                        "sarankan menekan tombol \"Jalankan ${s.name} di GitHub\" pada pesan berisi lampiran. Hasilnya akan dikirim kembali ke percakapan.)\n")
                }
            }
        }
        conv.summary?.let { sb.append("\n\n# Ringkasan percakapan sebelumnya\n").append(it) }
        if (extra.isNotBlank()) sb.append("\n\n").append(extra)
        return sb.toString()
    }

    private fun userContent(text: String, attachments: List<Attachment>, model: ModelInfo?, provider: Provider): JsonElement {
        if (attachments.isEmpty()) return JsonPrimitive(text)
        val parts = mutableListOf<JsonObject>()
        val notes = StringBuilder()
        val textAtt = attachments.filter { it.isText }
        val ctxChars = ((model?.contextLength ?: 32000) * 3.5 * 0.5).toInt()
        val perFile = if (textAtt.isEmpty()) 0 else (ctxChars / textAtt.size).coerceAtLeast(2000)
        for (a in attachments) {
            when {
                a.isImage -> if (model != null && !model.inputImage) {
                    notes.append("\n[Gambar \"${a.name}\" tidak dikirim: model ini tidak bisa membaca gambar.]")
                } else {
                    parts += buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", Files.base64DataUrl(a.path, a.mime)) })
                    }
                }
                a.isText -> {
                    val (content, truncated) = Files.readTextLimited(a.path, perFile)
                    notes.append("\n\n[File: ${a.name}]\n```\n").append(content).append("\n```")
                    if (truncated) notes.append("\n[Catatan: file dipotong karena melebihi batas konteks model.]")
                }
                a.isPdf && LlmClient.isOpenRouter(provider) -> parts += buildJsonObject {
                    put("type", "file")
                    put("file", buildJsonObject {
                        put("filename", a.name)
                        put("file_data", Files.base64DataUrl(a.path, "application/pdf"))
                    })
                }
                else -> notes.append("\n[Lampiran \"${a.name}\" (${a.mime}, ${Files.humanSize(a.size)}) tidak dapat dibaca langsung oleh model. Jika skill GitHub seperti rea aktif, file ini sedang dianalisis otomatis di GitHub Actions dan laporannya akan dikirim ke percakapan ini. Jangan mengarang isinya; jelaskan singkat apa yang akan dianalisis dan minta pengguna menunggu laporan.]")
            }
        }
        val fullText = text + notes
        if (parts.isEmpty()) return JsonPrimitive(fullText)
        return JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", fullText) }) + parts)
    }

    private fun msg(role: String, content: JsonElement) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    private fun apiHistory(history: List<Message>, model: ModelInfo?, provider: Provider): List<JsonObject> =
        history.map { m ->
            if (m.role == "user") msg("user", userContent(m.content, m.attachments, model, provider))
            else {
                val prefix = if (m.kind == MsgKind.MEMBER) "[${Roles.byId(m.authorRole).name}] " else ""
                msg("assistant", JsonPrimitive(prefix + m.content))
            }
        }

    // ------------------------------------------------------------------
    // Pemanggilan model + cadangan
    // ------------------------------------------------------------------

    private class Target(val provider: Provider, val key: String, val ref: ModelRef, val info: ModelInfo?)

    private fun target(ref: ModelRef?): Target {
        if (ref == null) throw ApiException("Model belum dipilih.")
        val p = store.provider(ref.providerId) ?: throw ApiException("Provider untuk model ${ref.modelId} sudah dihapus.")
        return Target(p, store.apiKey(p.id), ref, store.model(ref))
    }

    /** Streaming ke pesan [msgId]; jika model utama gagal dan ada cadangan, otomatis pindah. */
    private suspend fun streamInto(
        convId: String,
        msgId: String,
        member: TeamMember,
        turn: WebTurn? = null,
        build: (ModelInfo?, Provider) -> List<JsonObject>,
    ): ChatResult? {
        val candidates = listOfNotNull(member.model, member.fallback).distinct()
        var lastError: Exception? = null
        for ((index, ref) in candidates.withIndex()) {
            try {
                val t = target(ref)
                store.editMessage(convId, msgId) {
                    it.copy(modelLabel = store.modelLabel(ref), content = "", reasoning = "", images = emptyList(), streaming = true)
                }
                val content = StringBuilder()
                val reasoning = StringBuilder()
                val images = mutableListOf<String>()
                var lastPush = 0L
                var firstAt = 0L
                val reasoningStart = System.currentTimeMillis()
                val payload = withContext(Dispatchers.IO) { build(t.info, t.provider) }
                val web = turn?.native(t.provider.isPlan) == true
                val lookup = turn?.lookup(t.provider.isPlan)
                val augmented = if (lookup == null) payload else {
                    store.editMessage(convId,msgId) { it.copy(webNotice = lookup.notice) }
                    val data = msg("user", JsonPrimitive(lookup.context()))
                    payload.dropLast(1) + data + payload.last()
                }
                val result = LlmClient.streamChat(t.provider, t.key, t.info, ref.modelId, augmented, member.effort, web) { d ->
                    content.append(d.content)
                    reasoning.append(d.reasoning)
                    images += d.images
                    val now = System.currentTimeMillis()
                    if (firstAt == 0L) firstAt = now
                    if (now - lastPush > 60 || d.images.isNotEmpty()) {
                        lastPush = now
                        val c = content.toString()
                        val r = reasoning.toString()
                        val rMs = if (c.isEmpty() && r.isNotEmpty()) now - reasoningStart else 0L
                        val elapsed = now - firstAt
                        val tps = if (elapsed > 400) (c.length + r.length) / 3.5 * 1000.0 / elapsed else 0.0
                        store.editMessage(convId, msgId) { m ->
                            m.copy(content = c, reasoning = r, reasoningMs = if (rMs > 0) rMs else m.reasoningMs, liveTps = tps)
                        }
                    }
                }
                val saved = result.images.mapNotNull { Files.saveGeneratedImage(it, store.mediaDir()) }
                val note = if (index > 0) "⚠️ Model utama gagal (${lastError?.message?.take(120)}). Dijawab oleh model cadangan.\n\n" else ""
                store.editMessage(convId, msgId) {
                    it.copy(
                        content = note + result.content,
                        citations = (lookup?.citations(result.content) ?: result.citations).map { c -> c.copy(end = c.end + note.length) },
                        usedWeb = result.usedWeb || lookup?.sources?.isNotEmpty() == true,
                        webNotice = lookup?.notice.orEmpty(),
                        reasoning = result.reasoning,
                        reasoningMs = result.reasoningMs,
                        images = saved,
                        stats = result.stats,
                        streaming = false,
                        liveTps = 0.0,
                        error = null,
                    )
                }
                return result.copy(content = result.content)
            } catch (e: CancellationException) {
                store.editMessage(convId, msgId) { it.copy(streaming = false, error = if (it.content.isBlank()) "Dihentikan." else null) }
                throw e
            } catch (e: Exception) {
                lastError = e
                // Never silently move plan usage to a paid API key.
                if (ref.providerId.startsWith("plan-")) break
            }
        }
        store.editMessage(convId, msgId) {
            it.copy(streaming = false, error = lastError?.message ?: "Gagal menghubungi model.")
        }
        return null
    }

    // ------------------------------------------------------------------
    // Rangkuman otomatis (hemat token)
    // ------------------------------------------------------------------

    suspend fun maybeSummarize(convId: String) {
        val conv = store.conversation(convId) ?: return
        val window = conv.messages.drop(conv.summarizedUpTo)
        if (window.size < 10) return
        val est = LlmClient.estimateTokens((conv.summary ?: "") + window.joinToString("\n") { it.content }) +
            window.sumOf { m -> m.attachments.filter { it.isText }.sumOf { (it.size / 3.5).toInt() } }
        val minCtx = conv.members.mapNotNull { store.model(it.model)?.contextLength }.minOrNull() ?: 32000
        if (est < minCtx * 0.65) return

        val cut = conv.messages.size - 6
        if (cut <= conv.summarizedUpTo) return
        val toSummarize = conv.messages.subList(conv.summarizedUpTo, cut)
            .filter { it.gitSession == null && it.error == null && it.kind != MsgKind.NOTE && it.kind != MsgKind.PLAN }
        val transcript = toSummarize.joinToString("\n\n") { m ->
            val who = if (m.role == "user") "Pengguna" else "Asisten (${Roles.byId(m.authorRole).name})"
            val att = if (m.attachments.isNotEmpty()) " [lampiran: ${m.attachments.joinToString { it.name }}]" else ""
            "$who$att: ${m.content.take(6000)}"
        }
        val ref = store.settings.value.summarizer ?: conv.members.firstOrNull()?.model ?: return
        val t = try { target(ref) } catch (e: Exception) { return }
        val messages = listOf(
            msg("system", JsonPrimitive(
                "Kamu adalah perangkum percakapan. Buat ringkasan padat namun lengkap dalam Bahasa Indonesia: " +
                    "tujuan pengguna, keputusan, fakta penting, kode/nama file penting, dan pekerjaan yang belum selesai. " +
                    "Jangan menambahkan informasi baru."
            )),
            msg("user", JsonPrimitive(
                (conv.summary?.let { "Ringkasan sebelumnya:\n$it\n\n" } ?: "") + "Percakapan yang perlu dirangkum:\n$transcript"
            )),
        )
        val result = try {
            LlmClient.streamChat(t.provider, t.key, t.info, ref.modelId, messages, "default") {}
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (result.content.isBlank()) return
        store.editConversation(convId, persist = true) { it.copy(summary = result.content.trim(), summarizedUpTo = cut) }
    }

    // ------------------------------------------------------------------
    // Solo
    // ------------------------------------------------------------------

    suspend fun runSolo(convId: String) {
        maybeSummarize(convId)
        val conv = store.conversation(convId) ?: return
        val member = conv.members.firstOrNull() ?: throw ApiException("Model belum dipilih.")
        val history = relevantHistory(conv, conv.messages.size, teamFinalOnly = false)
        val reply = Message(role = "assistant", authorRole = member.roleId, streaming = true, modelLabel = store.modelLabel(member.model))
        store.editConversation(convId) { it.copy(messages = it.messages + reply) }
        val turn = WebTurn(conv, history.lastOrNull()?.takeIf { it.role == "user" }?.content.orEmpty())
        val res = streamInto(convId, reply.id, member, turn) { info, provider ->
            listOf(msg("system", JsonPrimitive(systemPrompt(conv, member)))) + apiHistory(history, info, provider)
        }
        if (res != null) attachProject(convId, reply.id)
        store.editConversation(convId, persist = true) { it.copy(updatedAt = System.currentTimeMillis()) }
    }

    // ------------------------------------------------------------------
    // Team
    // ------------------------------------------------------------------

    private data class Assignment(val member: TeamMember, val task: String)

    suspend fun runTeam(convId: String) {
        maybeSummarize(convId)
        val conv = store.conversation(convId) ?: return
        val members = conv.members.filter { it.model != null }
        if (members.isEmpty()) throw ApiException("Belum ada anggota tim yang punya model.")
        val conductor = members.firstOrNull { it.roleId == "conductor" } ?: members.first()
        val workers = members.filter { it.id != conductor.id }.ifEmpty { listOf(conductor) }
        val lastUser = conv.messages.last { it.role == "user" }
        val history = relevantHistory(conv, conv.messages.size, teamFinalOnly = true)
        val previous = history.dropLast(1)

        // 1) Conductor membuat rencana
        val roster = workers.joinToString("\n") { m ->
            val r = Roles.byId(m.roleId)
            "- ${r.id} (${r.name}): ${r.tagline}"
        }
        val planMsg = Message(role = "assistant", kind = MsgKind.PLAN, authorRole = conductor.roleId, streaming = true)
        store.editConversation(convId) { it.copy(messages = it.messages + planMsg) }
        val planExtra = """
# Tugasmu sekarang: membuat rencana
Anggota tim yang tersedia:
$roster

Bagi permintaan terakhir pengguna menjadi tugas untuk anggota yang relevan (tidak harus semua).
Balas HANYA dengan JSON di dalam blok ```json seperti ini:
```json
{"assignments":[{"role":"forge","task":"..."},{"role":"lens","task":"..."}]}
```
""".trim()
        val planRes = streamInto(convId, planMsg.id, conductor) { info, provider ->
            listOf(msg("system", JsonPrimitive(systemPrompt(conv, conductor, planExtra)))) +
                apiHistory(previous, info, provider) +
                msg("user", userContent(lastUser.content, lastUser.attachments, info, provider))
        }
        val assignments = parsePlan(planRes?.content.orEmpty(), workers)
            .ifEmpty { workers.map { Assignment(it, "Jawab permintaan pengguna sesuai keahlianmu.") } }
        val planText = "Rencana tugas:\n" + assignments.joinToString("\n") { a ->
            val r = Roles.byId(a.member.roleId)
            "• ${r.emoji} **${r.name}** — ${a.task}"
        }
        store.editMessage(convId, planMsg.id) { it.copy(content = planText, error = null) }

        // 2) Anggota bekerja paralel
        val memberMsgs = assignments.map { a ->
            Message(role = "assistant", kind = MsgKind.MEMBER, authorRole = a.member.roleId, streaming = true,
                modelLabel = store.modelLabel(a.member.model))
        }
        store.editConversation(convId) { it.copy(messages = it.messages + memberMsgs) }
        val turn = WebTurn(conv, lastUser.content)
        val outputs = coroutineScope {
            assignments.mapIndexed { i, a ->
                async {
                    val res = streamInto(convId, memberMsgs[i].id, a.member, turn) { info, provider ->
                        val task = "\n\n---\nTugas khusus untukmu dari Conductor: ${a.task}\n" +
                            "Anggota lain mengerjakan bagian lain; fokus pada tugasmu."
                        listOf(msg("system", JsonPrimitive(systemPrompt(conv, a.member)))) +
                            apiHistory(previous, info, provider) +
                            msg("user", userContent(lastUser.content + task, lastUser.attachments, info, provider))
                    }
                    a to (res?.content ?: "(gagal: tidak ada jawaban)")
                }
            }.awaitAll()
        }

        // 3) Conductor menyatukan hasil
        val finalMsg = Message(role = "assistant", kind = MsgKind.FINAL, authorRole = conductor.roleId, streaming = true)
        store.editConversation(convId) { it.copy(messages = it.messages + finalMsg) }
        val combined = outputs.joinToString("\n\n") { (a, out) -> "### ${Roles.byId(a.member.roleId).name}\nTugas: ${a.task}\n\n$out" }
        val res = streamInto(convId, finalMsg.id, conductor, turn) { info, provider ->
            listOf(msg("system", JsonPrimitive(systemPrompt(conv, conductor)))) +
                apiHistory(previous, info, provider) +
                msg("user", JsonPrimitive(
                    "Permintaan pengguna:\n${lastUser.content}\n\nHasil kerja anggota tim:\n\n$combined\n\n---\n" +
                        "Satukan menjadi satu jawaban akhir yang utuh untuk pengguna. Perbaiki kontradiksi. " +
                        "Jika ada file proyek, sertakan versi final LENGKAP setiap file dalam blok ```file:path."
                ))
        }
        if (res != null) attachProject(convId, finalMsg.id)
        store.editConversation(convId, persist = true) { it.copy(updatedAt = System.currentTimeMillis()) }
    }

    /** Buat judul percakapan singkat (2–4 kata) dengan AI setelah balasan pertama. */
    suspend fun maybeAutoTitle(convId: String) {
        val conv = store.conversation(convId) ?: return
        if (conv.autoTitled) return
        val firstUser = conv.messages.firstOrNull { it.gitSession == null && it.role == "user" && it.content.isNotBlank() } ?: return
        val ref = store.settings.value.summarizer ?: conv.members.firstOrNull { it.model != null }?.model ?: return
        val title = try {
            val t = target(ref)
            val res = LlmClient.streamChat(
                t.provider, t.key, null, ref.modelId,
                listOf(
                    msg("system", JsonPrimitive(
                        "Buat judul percakapan yang sangat singkat, 2 sampai 4 kata, dalam bahasa pengguna. " +
                            "Balas HANYA judulnya, tanpa tanda kutip, tanpa titik."
                    )),
                    msg("user", JsonPrimitive(firstUser.content.take(600))),
                ),
                "default",
            ) {}
            res.content.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.trim('"', '\'', '*', '#', '.', ' ')?.take(36)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        store.editConversation(convId, persist = true) {
            it.copy(title = title?.takeIf { t -> t.isNotBlank() } ?: it.title, autoTitled = true)
        }
    }

    private fun parsePlan(text: String, workers: List<TeamMember>): List<Assignment> {
        return try {
            val a = text.indexOf('{')
            val b = text.lastIndexOf('}')
            val jsonText = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(text)?.groupValues?.get(1)
                ?: if (a >= 0 && b > a) text.substring(a, b + 1) else return emptyList()
            val root = LumiJson.parseToJsonElement(jsonText.trim()).jsonObject
            val arr = root["assignments"] as? JsonArray ?: return emptyList()
            val used = mutableSetOf<String>()
            arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val role = (o["role"] as? JsonPrimitive)?.contentOrNull?.lowercase()?.trim() ?: return@mapNotNull null
                val task = (o["task"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val m = workers.firstOrNull { w ->
                    w.id !in used && (w.roleId == role || Roles.byId(w.roleId).name.lowercase() == role)
                } ?: return@mapNotNull null
                used += m.id
                Assignment(m, task)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ------------------------------------------------------------------
    // Proyek
    // ------------------------------------------------------------------

    /** File proyek dari pesan; untuk Team, jika jawaban akhir tidak memuat file, ambil dari anggota. */
    fun projectFiles(conv: Conversation, msgId: String): List<Pair<String, String>> {
        val idx = conv.messages.indexOfFirst { it.id == msgId }
        if (idx < 0) return emptyList()
        val m = conv.messages[idx]
        val own = ProjectParser.extract(m.content)
        if (own.isNotEmpty() || m.kind != MsgKind.FINAL) return own
        val merged = linkedMapOf<String, String>()
        var i = idx - 1
        val members = mutableListOf<Message>()
        while (i >= 0 && conv.messages[i].kind == MsgKind.MEMBER) { members.add(0, conv.messages[i]); i-- }
        members.forEach { mm -> ProjectParser.extract(mm.content).forEach { (p, c) -> merged[p] = c } }
        return merged.toList()
    }

    private fun attachProject(convId: String, msgId: String) {
        val conv = store.conversation(convId) ?: return
        val files = projectFiles(conv, msgId)
        if (files.isEmpty()) return
        store.editMessage(convId, msgId) {
            it.copy(project = ProjectState(fileCount = files.size, repo = conv.repo, isAndroid = ProjectParser.isAndroid(files)))
        }
    }
}
