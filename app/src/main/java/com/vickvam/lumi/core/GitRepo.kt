package com.vickvam.lumi.core

import android.app.Application
import android.util.Base64
import com.vickvam.lumi.api.Http
import com.vickvam.lumi.data.Attachment
import com.vickvam.lumi.data.GitTarget
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.net.URLEncoder
import java.util.zip.ZipInputStream

internal class GitRepo(
    private val app: Application, private val target: GitTarget, private val token: String,
    private val attachments: List<Attachment>, private val active: () -> Unit
) {
    private val repo = target.repo
    private val branch = target.branch
    private val base = "https://api.github.com/repos/$repo"
    private val api = Http.client.newBuilder().retryOnConnectionFailure(false)
        .followSslRedirects(false).followRedirects(false).build()
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun path(s: String) = s.split('/').joinToString("/") { enc(it) }
    private fun obj(vararg fields: Pair<String, Any>) = JSONObject(mapOf(*fields))
    private fun req(url: String): Request.Builder {
        active()
        require(url.startsWith("$base/") || url == base || url.startsWith("https://api.github.com/search/code?") ||
            url.startsWith("https://uploads.github.com/repos/$repo/releases/"))
        return Request.Builder().url(url).header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json").header("X-GitHub-Api-Version", "2022-11-28")
    }
    private fun call(route: String, method: String = "GET", data: JSONObject? = null): String {
        val url = if (route.startsWith("/search/code?")) "https://api.github.com$route" else base + route
        val body = if (method == "GET") null else (data ?: JSONObject()).toString().toRequestBody(Http.JSON)
        return api.newCall(req(url).method(method, body).build()).execute().use { r ->
            check(r.isSuccessful) { "GitHub HTTP ${r.code} · ${when(r.code) {
                401, 403 -> "Periksa login, izin, atau batas GitHub."
                404 -> "Tidak ditemukan atau akun tidak punya akses."
                409, 422 -> "Konflik atau parameter tidak valid. Muat ulang data sebelum mengubah."
                else -> "Operasi gagal."
            }}" }
            val src = r.body!!.source()
            check(!src.request(12_000_001)) { "Respons terlalu besar. Pilih folder atau halaman yang lebih kecil." }
            src.readUtf8().ifBlank { "{}" }
        }
    }
    fun info() = JSONObject(call("")).also { check(it.getString("full_name").equals(repo, true)) }
    private fun head() = JSONObject(call("/git/ref/heads/${path(branch)}")).getJSONObject("object").getString("sha")
    private fun changes(a: JSONObject): List<JSONObject> {
        val files = a.getJSONArray("files")
        require(files.length() in 1..30)
        return (0 until files.length()).map { files.getJSONObject(it) }.also { list ->
            require(list.map { it.getString("path") }.distinct().size == list.size)
            list.forEach { file ->
                require(GitPolicy.path(file.getString("path")))
                require(file.optBoolean("delete") || file.opt("content") is String || file.has("find"))
            }
        }
    }
    private fun file(p: String, ref: String): String {
        require(GitPolicy.path(p))
        val f = JSONObject(call("/contents/${path(p)}?ref=${enc(ref)}"))
        check(f.getString("type") == "file" && f.getString("encoding") == "base64")
        val bytes = Base64.decode(f.getString("content"), Base64.DEFAULT)
        require(bytes.none { it.toInt() == 0 }) { "Berkas biner." }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }
    private fun treeEntry(p: String, mode: String = "100644") = obj("path" to p, "mode" to mode, "type" to "blob")
    private fun push(parent: String, tree: JSONArray, message: String): String {
        val root = JSONObject(call("/git/commits/$parent")).getJSONObject("tree").getString("sha")
        val next = JSONObject(call("/git/trees", "POST", obj("base_tree" to root, "tree" to tree))).getString("sha")
        require(next != root) { "Tidak ada perubahan." }
        val sha = JSONObject(call("/git/commits", "POST", obj("message" to message, "tree" to next,
            "parents" to JSONArray().put(parent)))).getString("sha")
        check(head() == parent) { "Branch sudah berubah. Baca kembali sebelum push." }
        call("/git/refs/heads/${path(branch)}", "PATCH", obj("sha" to sha, "force" to false))
        return "Commit https://github.com/$repo/commit/$sha"
    }
    private fun commit(a: JSONObject): String {
        val parent = head()
        check(a.getString("sha") == parent) { "SHA bukan HEAD terbaru. Baca ulang dengan info." }
        val snapshot = JSONObject(call("/git/trees/$parent?recursive=1"))
        check(!snapshot.optBoolean("truncated")) { "Pohon file tidak lengkap. Push dibatalkan agar mode file tetap aman." }
        val files = snapshot.getJSONArray("tree")
        val modes = (0 until files.length()).associate { index ->
            val item = files.getJSONObject(index)
            item.getString("path") to item.getString("mode")
        }
        val entries = JSONArray()
        for (change in changes(a)) {
            val p = change.getString("path")
            val mode = modes[p] ?: "100644"
            require(mode == "100644" || mode == "100755") { "Path bukan file reguler." }
            val entry = treeEntry(p, mode)
            when {
                change.optBoolean("delete") -> entry.put("sha", JSONObject.NULL)
                change.has("find") -> {
                    val old = file(p, parent)
                    val find = change.getString("find")
                    require(find.isNotEmpty() && old.indexOf(find) >= 0 && old.indexOf(find) == old.lastIndexOf(find)) {
                        "Teks pengganti harus cocok tepat satu kali di $p."
                    }
                    entry.put("content", old.replaceFirst(find, change.getString("replace")))
                }
                else -> entry.put("content", change.getString("content"))
            }
            entries.put(entry)
        }
        return push(parent, entries, a.getString("message"))
    }
    // Revert the exact tip only. Reuse the parent's tree to preserve file modes, moves and binary files.
    private fun revert(sha: String): String {
        require(head() == sha) { "Hanya commit terakhir dapat di-revert." }
        val parents = JSONObject(call("/git/commits/$sha")).getJSONArray("parents")
        require(parents.length() == 1) { "Commit awal atau merge tidak didukung." }
        val prev = parents.getJSONObject(0).getString("sha")
        val tree = JSONObject(call("/git/commits/$prev")).getJSONObject("tree").getString("sha")
        val result = JSONObject(call("/git/commits", "POST", obj("message" to "Revert $sha", "tree" to tree,
            "parents" to JSONArray().put(sha)))).getString("sha")
        call("/git/refs/heads/${path(branch)}", "PATCH", obj("sha" to result, "force" to false))
        return "Revert https://github.com/$repo/commit/$result"
    }
    private fun binary(route: String): Response {
        val first = api.newCall(req(base + route).header("Accept", "application/octet-stream").build()).execute()
        if (!first.isRedirect) return first
        val location = first.use { it.header("Location") } ?: error("URL unduhan kosong")
        require(location.startsWith("https://"))
        // Signed download is fetched separately, without the GitHub authorization header.
        return api.newCall(Request.Builder().url(location).build()).execute()
    }
    private fun download(route: String, out: File) {
        binary(route).use { r ->
            check(r.isSuccessful) { "Unduhan gagal HTTP ${r.code}" }
            r.body!!.byteStream().use { input -> out.outputStream().use { dest ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    active()
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= 512L * 1024 * 1024) { "Batas unduhan 512 MB." }
                    dest.write(buffer, 0, n)
                }
            } }
        }
    }
    private fun logs(id: Long): String = binary("/actions/jobs/$id/logs").use { r ->
        check(r.isSuccessful) { "Log belum tersedia." }
        val tail = StringBuilder()
        r.body!!.charStream().use { input ->
            val chars = CharArray(8192)
            while (true) {
                active()
                val n = input.read(chars)
                if (n < 0) break
                tail.append(chars, 0, n)
                if (tail.length > 48000) tail.delete(0, tail.length - 32000)
            }
        }
        val errors = tail.lines().filter { it.contains("error", true) || "e: " in it || "FAILED" in it }
        (errors.joinToString("\n").take(5000) + "\n" + tail.takeLast(6000))
    }
    private fun safeName(name: String) = name.also {
        require(it.matches(Regex("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,149}")))
    }
    private fun upload(id: Long, a: JSONObject): String {
        val tmp = File.createTempFile("art", ".zip", app.cacheDir)
        val apk = File.createTempFile("rel", ".apk", app.cacheDir)
        try {
            val name: String
            val source: File
            if (a.has("artifact")) {
                val artifact = a.getLong("artifact")
                download("/actions/artifacts/$artifact/zip", tmp)
                name = safeName(a.getString("name"))
                require(name.endsWith(".apk", true))
                ZipInputStream(tmp.inputStream().buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: error("APK tidak ditemukan dalam artifact.")
                        if (!entry.isDirectory && entry.name.substringAfterLast('/') == name) {
                            apk.outputStream().use { dest ->
                                val buf = ByteArray(65536)
                                var total = 0L
                                while (true) {
                                    active()
                                    val n = zip.read(buf)
                                    if (n < 0) break
                                    total += n
                                    require(total <= 512L * 1024 * 1024)
                                    dest.write(buf, 0, n)
                                }
                            }
                            break
                        }
                    }
                }
                source = apk
            } else {
                val attachment = attachments.single { it.name == a.getString("name") }
                name = safeName(attachment.name)
                source = File(attachment.path)
            }
            val url = "https://uploads.github.com/repos/$repo/releases/$id/assets?name=${enc(name)}"
            val request = req(url).post(source.asRequestBody("application/octet-stream".toMediaType())).build()
            return api.newCall(request).execute().use {
                check(it.isSuccessful) { "Unggah gagal HTTP ${it.code}" }
                JSONObject(it.body!!.string()).getString("browser_download_url")
            }
        } finally { tmp.delete(); apk.delete() }
    }

    private fun compact(raw: String): String {
        val keys = setOf("url","node_id","avatar_url","gravatar_id","permissions","owner","sender","repository",
            "head_repository","base_repo","_links","creator","actor","triggering_actor","links","author_association")
        fun prune(value: Any): Any = when (value) {
            is JSONObject -> JSONObject().also { o ->
                for (k in value.keys()) if (k !in keys && !k.endsWith("_url") || k in setOf("html_url","browser_download_url")) {
                    o.put(k, prune(value.get(k)))
                }
            }
            is JSONArray -> JSONArray().also { arr -> for (i in 0 until value.length()) arr.put(prune(value.get(i))) }
            else -> value
        }
        return prune(JSONTokener(raw).nextValue()).toString()
    }
    suspend fun execute(a: JSONObject, metadata: JSONObject, approve: suspend (String) -> Boolean): String {
        val op = a.getString("op")
        val edits = if (op == "push") changes(a) else emptyList()
        val verdict = GitPolicy.decide(target.mode, op, branch, metadata.getString("default_branch"),
            edits.map { it.getString("path") }, edits.any { it.optBoolean("delete") })
        when (verdict) {
            GitPolicy.Decision.DENY -> error("Operasi $op tidak diizinkan dalam mode ini.")
            GitPolicy.Decision.ASK -> if (!approve(a.toString(2))) throw GitDenied()
            else -> Unit
        }
        active()
        fun id() = a.getLong("id").also { require(it > 0) }
        fun field(key: String) = a.getString(key).also { require(it.isNotBlank()) }
        fun sha() = field("sha").also { require(it.matches(Regex("[0-9a-f]{40}"))) }
        fun ref() = field("ref").also { require(GitPolicy.branch(it)) }
        fun fields(vararg keys: String) = JSONObject().also { result ->
            for (k in keys) if (a.has(k)) result.put(k, a.getString(k))
        }
        val page = "per_page=10&page=" + a.optInt("page", 1).coerceIn(1,1000)
        val b = enc(branch)
        val output = when (op) {
            "info" -> "$repo @ $branch HEAD=${head()} default=${metadata.getString("default_branch")} private=${metadata.getBoolean("private")}"
            "branches" -> compact(call("/branches?$page"))
            "tree" -> {
                val root = a.optString("path").trim('/')
                val tree = JSONObject(call("/git/trees/${head()}?recursive=1"))
                val items = tree.getJSONArray("tree")
                val paths = (0 until items.length()).asSequence().map { items.getJSONObject(it).getString("path") }
                    .filter { root.isEmpty() || it.startsWith("$root/") }.joinToString("\n")
                "truncated=${tree.optBoolean("truncated")}\n$paths"
            }
            "read" -> file(field("path"), a.optString("sha").ifBlank { branch }.also { require(GitPolicy.branch(it)) })
            "search" -> {
                val q = field("query")
                require(q.length <= 160 && ':' !in q && q.none { it.isISOControl() })
                compact(call("/search/code?q=" + enc("$q repo:$repo") + "&$page"))
            }
            "commits" -> compact(call("/commits?sha=$b&$page"))
            "commit" -> compact(call("/commits/${sha()}?$page"))
            "issues" -> compact(call("/issues?state=all&$page"))
            "issue" -> compact(call("/issues/${id()}"))
            "comments" -> compact(call("/issues/${id()}/comments?$page"))
            "prs" -> compact(call("/pulls?state=all&$page"))
            "pr" -> compact(call("/pulls/${id()}"))
            "diff" -> compact(call("/pulls/${id()}/files?$page"))
            "reviews" -> compact(call("/pulls/${id()}/reviews?$page"))
            "workflows" -> compact(call("/actions/workflows?$page"))
            "runs" -> compact(call("/actions/runs?branch=$b&$page"))
            "jobs" -> compact(call("/actions/runs/${id()}/jobs?$page"))
            "wait" -> {
                var status = ""
                for (i in 0..24) {
                    val run = JSONObject(call("/actions/runs/${id()}"))
                    status = "${run.optString("head_sha")} ${run.optString("status")} ${run.optString("conclusion")} ${run.optString("html_url")}"
                    if (run.optString("status") == "completed" || i == 24) break
                    delay(5000)
                }
                status
            }
            "logs" -> logs(id())
            "artifacts" -> compact(call("/actions/runs/${id()}/artifacts?$page"))
            "releases" -> compact(call("/releases?$page"))
            "download" -> {
                val artifact = field("kind") == "artifact"
                val route = if (artifact) "/actions/artifacts/${id()}/zip" else "/releases/assets/${id()}"
                val name = if (artifact) "artifact-${id()}.zip" else safeName(JSONObject(call(route)).getString("name"))
                val tmp = File.createTempFile("github", ".bin", app.cacheDir)
                try {
                    download(route, tmp)
                    Files.saveToDownloads(app, tmp, name)
                } finally { tmp.delete() }
            }
            "branch" -> compact(call("/git/refs", "POST", obj("ref" to "refs/heads/${ref()}", "sha" to head())))
            "push" -> commit(a)
            "revert" -> revert(sha())
            "create_issue" -> compact(call("/issues", "POST", fields("title","body")))
            "edit_issue" -> compact(call("/issues/${id()}", "PATCH", fields("title","body","state")))
            "comment" -> compact(call("/issues/${id()}/comments", "POST", fields("body")))
            "create_pr" -> compact(call("/pulls", "POST", fields("title","body").put("head",branch).put("base",ref())))
            "edit_pr" -> compact(call("/pulls/${id()}", "PATCH", fields("title","body","state")))
            "review" -> compact(call("/pulls/${id()}/reviews","POST",fields("body","event").put("commit_id",sha())))
            "merge" -> compact(call("/pulls/${id()}/merge","PUT",obj("sha" to sha())))
            "dispatch" -> compact(call("/actions/workflows/${id()}/dispatches","POST",
                obj("ref" to branch, "inputs" to (a.optJSONObject("inputs") ?: JSONObject()))))
            "rerun","cancel" -> compact(call("/actions/runs/${id()}/$op","POST"))
            "release" -> {
                require(head() == sha()) { "HEAD berubah." }
                val tag = field("tag").also { require(GitPolicy.branch(it)) }
                val existing = try { JSONObject(call("/git/ref/tags/${path(tag)}")) } catch (e: IllegalStateException) {
                    if (e.message?.startsWith("GitHub HTTP 404") == true) null else throw e
                }
                require(existing == null || existing.getJSONObject("object").getString("sha") == sha()) { "Tag sudah digunakan untuk commit lain." }
                compact(call("/releases", "POST", fields("name","body").put("tag_name",tag).put("target_commitish",sha())))
            }
            "upload" -> upload(id(), a)
            else -> error("Operasi tidak dikenal")
        }
        val start = a.optInt("offset",0).coerceIn(0,output.length)
        val end = minOf(output.length, start + 12000)
        return output.substring(start,end) + if (end < output.length) "\n[lanjut offset=$end]" else ""
    }
}
internal class GitDenied : Exception()
