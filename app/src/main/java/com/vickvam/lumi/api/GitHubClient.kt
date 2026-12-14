package com.vickvam.lumi.api

import android.util.Base64
import com.vickvam.lumi.data.LumiJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val interval: Int,
    val expiresIn: Int,
)

data class RepoFile(val path: String, val bytes: ByteArray)

data class RunStatus(val status: String, val conclusion: String?, val htmlUrl: String?, val createdAt: String? = null)

data class ReleaseAsset(val name: String, val downloadUrl: String, val size: Long)

private fun JsonElement?.s(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonElement?.o(): JsonObject? = this as? JsonObject

/** Integrasi GitHub: login Device Flow, repo per proyek, push file, Actions, release. */
object GitHubClient {
    const val SCOPES = "public_repo workflow delete_repo"
    private const val API = "https://api.github.com"

    // ---------------- Login (Device Flow) ----------------
    suspend fun startDeviceFlow(clientId: String, privateRepos: Boolean = false): DeviceCode = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://github.com/login/device/code")
            .header("Accept", "application/json")
            .post(FormBody.Builder().add("client_id", clientId).add("scope", if (privateRepos) "repo workflow delete_repo" else SCOPES).build())
            .build()
        Http.client.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            val o = try { LumiJson.parseToJsonElement(body).jsonObject } catch (e: Exception) {
                throw ApiException("Respons GitHub tidak valid: ${body.take(200)}")
            }
            o["error"].s()?.let {
                throw ApiException(
                    if (it == "device_flow_disabled") "Device Flow belum diaktifkan di pengaturan OAuth App kamu."
                    else "GitHub: ${o["error_description"].s() ?: it}"
                )
            }
            DeviceCode(
                deviceCode = o["device_code"].s()!!,
                userCode = o["user_code"].s()!!,
                verificationUri = o["verification_uri"].s() ?: "https://github.com/login/device",
                interval = (o["interval"] as? JsonPrimitive)?.intOrNull ?: 5,
                expiresIn = (o["expires_in"] as? JsonPrimitive)?.intOrNull ?: 900,
            )
        }
    }

    /** Menunggu user menyetujui di github.com, lalu mengembalikan access token. */
    suspend fun pollToken(clientId: String, code: DeviceCode): String = withContext(Dispatchers.IO) {
        var interval = code.interval
        val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(interval * 1000L)
            val req = Request.Builder().url("https://github.com/login/oauth/access_token")
                .header("Accept", "application/json")
                .post(
                    FormBody.Builder().add("client_id", clientId)
                        .add("device_code", code.deviceCode)
                        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code").build()
                ).build()
            val o = Http.client.newCall(req).execute().use { LumiJson.parseToJsonElement(it.body!!.string()).jsonObject }
            o["access_token"].s()?.let { return@withContext it }
            when (o["error"].s()) {
                "authorization_pending" -> {}
                "slow_down" -> interval += 5
                "expired_token" -> throw ApiException("Kode kedaluwarsa, silakan ulangi.")
                "access_denied" -> throw ApiException("Login dibatalkan.")
                else -> throw ApiException("GitHub: ${o["error_description"].s() ?: o.toString()}")
            }
        }
        throw ApiException("Waktu login habis.")
    }

    // ---------------- REST helper ----------------
    private fun request(token: String?, path: String, method: String = "GET", body: RequestBody? = null): Pair<Int, String> {
        val url = if (path.startsWith("http")) path else API + path
        val b = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        if (!token.isNullOrEmpty()) b.header("Authorization", "Bearer $token")
        b.method(method, body ?: if (method == "GET" || method == "DELETE") null else "{}".toRequestBody(Http.JSON))
        Http.client.newCall(b.build()).execute().use { r -> return r.code to (r.body?.string().orEmpty()) }
    }

    private fun json(token: String?, path: String, method: String = "GET", body: JsonObject? = null): JsonElement {
        val (code, text) = request(token, path, method, body?.toString()?.toRequestBody(Http.JSON))
        if (code !in 200..299) {
            val msg = try { LumiJson.parseToJsonElement(text).o()?.get("message").s() } catch (e: Exception) { null }
            throw ApiException("GitHub $code: ${msg ?: text.take(200)}", code)
        }
        return if (text.isBlank()) JsonObject(emptyMap()) else LumiJson.parseToJsonElement(text)
    }

    suspend fun currentUser(token: String): String = withContext(Dispatchers.IO) {
        json(token, "/user").o()?.get("login").s() ?: throw ApiException("Gagal membaca akun GitHub")
    }

    // ---------------- Repo per proyek ----------------
    suspend fun createRepo(token: String, name: String, description: String): String = withContext(Dispatchers.IO) {
        val o = json(token, "/user/repos", "POST", buildJsonObject {
            put("name", name)
            put("description", description.take(300))
            put("private", false)
            put("auto_init", true)
        }).o()!!
        val full = o["full_name"].s()!!
        // Tunggu sampai commit awal tersedia
        repeat(10) {
            val (code, _) = request(token, "/repos/$full/git/ref/heads/main")
            if (code == 200) return@withContext full
            delay(1500)
        }
        full
    }

    suspend fun deleteRepo(token: String, fullName: String) = withContext(Dispatchers.IO) {
        val (code, text) = request(token, "/repos/$fullName", "DELETE")
        if (code != 204 && code != 404) throw ApiException("Gagal menghapus repo ($code): ${text.take(200)}", code)
    }

    /** Push banyak file sekaligus sebagai satu commit (Git Data API). */
    suspend fun pushFiles(token: String, fullName: String, files: List<RepoFile>, message: String, branch: String = "main"): String =
        withContext(Dispatchers.IO) {
            val ref = json(token, "/repos/$fullName/git/ref/heads/$branch").o()!!
            val headSha = ref["object"].o()!!["sha"].s()!!
            val headCommit = json(token, "/repos/$fullName/git/commits/$headSha").o()!!
            val baseTree = headCommit["tree"].o()!!["sha"].s()!!
            val entries = files.map { f ->
                val blob = json(token, "/repos/$fullName/git/blobs", "POST", buildJsonObject {
                    put("content", Base64.encodeToString(f.bytes, Base64.NO_WRAP))
                    put("encoding", "base64")
                }).o()!!
                buildJsonObject {
                    put("path", f.path.trimStart('/'))
                    put("mode", "100644")
                    put("type", "blob")
                    put("sha", blob["sha"].s()!!)
                }
            }
            val tree = json(token, "/repos/$fullName/git/trees", "POST", buildJsonObject {
                put("base_tree", baseTree)
                put("tree", JsonArray(entries))
            }).o()!!
            val commit = json(token, "/repos/$fullName/git/commits", "POST", buildJsonObject {
                put("message", message)
                put("tree", tree["sha"].s()!!)
                put("parents", JsonArray(listOf(JsonPrimitive(headSha))))
            }).o()!!
            val sha = commit["sha"].s()!!
            json(token, "/repos/$fullName/git/refs/heads/$branch", "PATCH", buildJsonObject {
                put("sha", sha)
                put("force", false)
            })
            sha
        }

    suspend fun latestRun(token: String?, fullName: String): RunStatus? = withContext(Dispatchers.IO) {
        val o = json(token, "/repos/$fullName/actions/runs?per_page=1").o() ?: return@withContext null
        val run = (o["workflow_runs"] as? JsonArray)?.firstOrNull().o() ?: return@withContext null
        RunStatus(run["status"].s() ?: "unknown", run["conclusion"].s(), run["html_url"].s(), run["created_at"].s())
    }

    suspend fun latestReleaseAssets(token: String?, fullName: String): List<ReleaseAsset> = withContext(Dispatchers.IO) {
        val (code, text) = request(token, "/repos/$fullName/releases/latest")
        if (code != 200) return@withContext emptyList()
        val o = LumiJson.parseToJsonElement(text).o() ?: return@withContext emptyList()
        (o["assets"] as? JsonArray)?.mapNotNull { a ->
            val ao = a.o() ?: return@mapNotNull null
            ReleaseAsset(
                ao["name"].s() ?: "file",
                ao["browser_download_url"].s() ?: return@mapNotNull null,
                (ao["size"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0,
            )
        } ?: emptyList()
    }

    suspend fun downloadTo(url: String, token: String?, out: File) = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).header("Accept", "application/octet-stream")
        if (!token.isNullOrEmpty() && url.startsWith(API)) b.header("Authorization", "Bearer $token")
        Http.client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Unduhan gagal (${r.code})", r.code)
            out.outputStream().use { os -> r.body!!.byteStream().copyTo(os) }
        }
    }

    suspend fun downloadText(url: String, token: String? = null): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url)
        if (!token.isNullOrEmpty() && url.startsWith(API)) b.header("Authorization", "Bearer $token")
        Http.client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Gagal mengunduh ($url): ${r.code}", r.code)
            r.body!!.string()
        }
    }

    // ---------------- Isi repo (untuk skill) ----------------
    /** Semua path file di repo (rekursif). */
    suspend fun treePaths(token: String?, owner: String, repo: String, ref: String?): List<String> = withContext(Dispatchers.IO) {
        val o = json(token, "/repos/$owner/$repo/git/trees/${ref ?: "HEAD"}?recursive=1").o() ?: return@withContext emptyList()
        (o["tree"] as? JsonArray)?.mapNotNull { e ->
            val t = e.o() ?: return@mapNotNull null
            if (t["type"].s() == "blob") t["path"].s() else null
        } ?: emptyList()
    }

    data class ContentItem(val name: String, val path: String, val type: String, val downloadUrl: String?)

    suspend fun listContents(token: String?, owner: String, repo: String, path: String, ref: String?): List<ContentItem> =
        withContext(Dispatchers.IO) {
            val q = if (ref != null) "?ref=$ref" else ""
            val el = json(token, "/repos/$owner/$repo/contents/${path.trim('/')}$q")
            val arr = (el as? JsonArray) ?: JsonArray(listOf(el))
            arr.mapNotNull { e ->
                val o = e.o() ?: return@mapNotNull null
                ContentItem(o["name"].s() ?: "", o["path"].s() ?: "", o["type"].s() ?: "file", o["download_url"].s())
            }
        }
}
