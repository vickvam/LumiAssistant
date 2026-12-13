package com.vickvam.lumi.api

import android.net.Uri
import android.util.Base64
import com.vickvam.lumi.data.Provider
import com.vickvam.lumi.data.SecureStore
import kotlinx.coroutines.*
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import okio.source
import okio.buffer
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Only the official plan endpoints may receive these credentials. */
object PlanAuth {
    const val API = "https://api.openai.com/v1"
    private const val ISSUER = "https://auth.openai.com"
    private const val NEW = "dynamic_agent_client"
    private const val DIRECT = "chatgpt.tokens.use.direct"
    private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    private val random = SecureRandom()
    private val lock = Any()
    lateinit var vault: SecureStore
    internal val http = Http.client.newBuilder().followRedirects(false)
        .followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val auth = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    private fun decode(s: String) = Base64.decode(s, FLAGS)
    private fun encode(b: ByteArray) = Base64.encodeToString(b, FLAGS)
    private fun randomValue() = encode(ByteArray(32).also { random.nextBytes(it) })
    private fun read(id: String) = vault.get("oauth_$id")?.let { parse(it) }

    // Never include raw OAuth JSON in exceptions displayed by the chat UI.
    private fun parse(raw: String) = try {
        JSONObject(raw)
    } catch (_: org.json.JSONException) {
        error("Data otorisasi tidak valid. Masuk kembali di Provider.")
    }
    private fun endpoint(name: String): String {
        val config = get("$ISSUER/.well-known/openid-configuration")
        check(config.getString("issuer") == ISSUER)
        return config.getString(name).also { check(it.startsWith("$ISSUER/")) }
    }

    private fun get(url: String) = auth.newCall(Request.Builder().url(url).build()).execute().use {
        check(it.isSuccessful) { "Verifikasi OpenAI gagal (HTTP ${it.code})." }
        parse(it.body!!.string())
    }

    private fun post(client: String, vararg fields: Pair<String, String>, revoke: Boolean = false): JSONObject {
        val form = FormBody.Builder().add("client_id", client)
        if (!revoke) form.add("resource", API)
        fields.forEach { form.add(it.first, it.second) }
        val url = if (revoke) endpoint("revocation_endpoint") else "$ISSUER/api/accounts/oauth/token"
        return auth.newCall(Request.Builder().url(url).post(form.build()).build()).execute().use {
            check(it.isSuccessful) { "Otorisasi ChatGPT gagal (HTTP ${it.code}). Masuk lagi di Provider." }
            if (revoke) JSONObject() else parse(it.body!!.string())
        }
    }

    private fun verify(jwt: String, client: String, nonce: String): JSONObject {
        val parts = jwt.split('.')
        check(parts.size == 3)
        val header = JSONObject(String(decode(parts[0])))
        check(header.getString("alg") == "RS256")
        val keys = get(endpoint("jwks_uri")).getJSONArray("keys")
        val key = (0 until keys.length()).map { keys.getJSONObject(it) }.first {
            it.getString("kid") == header.getString("kid") && it.getString("kty") == "RSA"
        }
        val spec = RSAPublicKeySpec(BigInteger(1, decode(key.getString("n"))), BigInteger(1, decode(key.getString("e"))))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec))
        verifier.update((parts[0] + "." + parts[1]).toByteArray())
        check(verifier.verify(decode(parts[2])))
        val info = JSONObject(String(decode(parts[1])))
        val aud = info.optJSONArray("aud")
        check(if (aud == null) info.getString("aud") == client else
            (0 until aud.length()).any { aud.getString(it) == client } &&
                (aud.length() == 1 || info.optString("azp") == client))
        check(info.optString("azp", client) == client && info.getString("iss") == ISSUER)
        check(info.getLong("exp") > System.currentTimeMillis() / 1000 && info.getString("nonce") == nonce)
        check(info.getString("sub").isNotBlank())
        return info
    }

    private fun save(id: String, session: JSONObject, tokens: JSONObject): String {
        val scopes = tokens.optString("scope", session.optString("scope"))
        check(scopes.split(' ').containsAll(listOf(DIRECT, "resource.invoke"))) {
            "Izin penggunaan paket ChatGPT belum diberikan. Periksa paket dan izin di ChatGPT."
        }
        val token = tokens.getString("access_token")
        check(token.isNotBlank() && tokens.getString("token_type").equals("Bearer", true))
        session.put("scope", scopes).put("access", token)
            .put("expiry", System.currentTimeMillis() + tokens.getLong("expires_in") * 1000L)
        if (tokens.has("refresh_token")) session.put("refresh", tokens.getString("refresh_token"))
        check(session.optString("refresh").isNotBlank()) { "Izin akses berkelanjutan belum tersedia." }
        vault.put("oauth_$id", session.toString())
        return token
    }

    // Serialize rotation and logout. Call only on Dispatchers.IO.
    fun access(id: String): String = synchronized(lock) {
        val session = read(id) ?: error("Masuk kembali ke ChatGPT di Provider.")
        if (session.getLong("expiry") > System.currentTimeMillis() + 60000L) session.getString("access")
        else save(id, session, post(session.getString("client"), "grant_type" to "refresh_token",
            "refresh_token" to session.getString("refresh")))
    }

    fun logout(id: String) = synchronized(lock) {
        val session = read(id)
        try {
            if (session != null) post(session.getString("client"), "token" to session.getString("refresh"),
                "token_type_hint" to "refresh_token", revoke = true)
        } finally {
            vault.put("oauth_$id", null)
        }
    }

    private suspend fun callback(server: ServerSocket, redirect: String, state: String): Uri {
        val end = android.os.SystemClock.elapsedRealtime() + 300000L
        server.soTimeout = 750
        while (android.os.SystemClock.elapsedRealtime() < end) {
            currentCoroutineContext().ensureActive()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                it.soTimeout = 2500
                val src = it.source().buffer()
                val line = try {
                    val first = src.readUtf8LineStrict(16384L)
                    var remaining = 32768L
                    while (remaining > 0L) {
                        val header = src.readUtf8LineStrict(remaining)
                        if (header.isEmpty()) break
                        remaining -= header.length + 2L
                    }
                    first
                } catch (_: java.io.IOException) { "" }
                val target = line.substringAfter("GET ", "").substringBefore(" ")
                val uri = Uri.parse(redirect.substringBefore("/auth/") + target)
                val valid = line.startsWith("GET /auth/callback?") && uri.getQueryParameters("state") == listOf(state)
                val status = if (valid) "200 OK" else "400 Bad Request"
                val msg = if (valid) "Kembali ke Lumi Assistant untuk melihat hasil login." else "Permintaan tidak valid."
                runCatching {
                    it.getOutputStream().write(("HTTP/1.1 $status\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\n" +
                        "Connection: close\r\n\r\n$msg").toByteArray())
                }
                if (valid) return uri
            }
        }
        error("Waktu masuk habis. Silakan coba lagi.")
    }

    suspend fun login(existing: Provider?, open: (String) -> Unit): Provider = withContext(Dispatchers.IO) {
        val id = existing?.id ?: "plan-" + UUID.randomUUID()
        val old = read(id)
        val host = vault.get("plan_host") ?: "urn:uuid:${UUID.randomUUID()}".also { vault.put("plan_host", it) }
        val state = randomValue()
        val nonce = randomValue()
        val verifier = randomValue()
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val (redirect, result) = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val url = "http://127.0.0.1:${server.localPort}/auth/callback"
            val builder = Uri.parse("$ISSUER/api/accounts/authorize").buildUpon()
                .appendQueryParameter("client_id", old?.getString("client") ?: NEW)
                .appendQueryParameter("ext_agent_host_id", host)
                .appendQueryParameter("response_type", "code").appendQueryParameter("redirect_uri", url)
                .appendQueryParameter("scope", "openid profile email offline_access resource.invoke $DIRECT")
                .appendQueryParameter("resource", API).appendQueryParameter("state", state)
                .appendQueryParameter("nonce", nonce).appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("code_challenge", challenge)
            if (old == null) builder.appendQueryParameter("agent_name_hint", "Lumi Assistant")
            withContext(Dispatchers.Main) { open(builder.build().toString()) }
            url to callback(server, url, state)
        }
        check(result.getQueryParameter("error") == null) { "Login atau izin ChatGPT ditolak." }
        val client = result.getQueryParameter("client_id") ?: old?.getString("client") ?: error("Registrasi belum selesai.")
        check(client.isNotBlank() && client != NEW && (old == null || client == old.getString("client")))
        val code = result.getQueryParameter("code") ?: error("Login tidak lengkap.")
        val tokens = post(client, "grant_type" to "authorization_code", "code" to code,
            "code_verifier" to verifier, "redirect_uri" to redirect)
        val info = verify(tokens.getString("id_token"), client, nonce)
        val subject = info.getString("sub")
        check(old == null || subject == old.getString("sub")) { "Akun berbeda. Tambahkan sebagai akun baru." }
        val session = JSONObject().put("sub", subject).put("client", client).put("id_token", tokens.getString("id_token"))
        val email = info.optString("email")
        currentCoroutineContext().ensureActive()
        synchronized(lock) { save(id, session, tokens) }
        Provider(id, "ChatGPT Subscription" + if (email.isBlank()) "" else " · $email", API)
    }
}
