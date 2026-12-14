package com.vickvam.lumi.api

import com.vickvam.lumi.data.LumiJson
import com.vickvam.lumi.data.WebCitation
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.vickvam.lumi.data.ModelInfo
import com.vickvam.lumi.data.Provider
import com.vickvam.lumi.data.Stats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int = 0) : Exception(message)

/** Satu potongan streaming. */
data class StreamDelta(
    val content: String = "",
    val reasoning: String = "",
    val images: List<String> = emptyList(),
)

data class ChatResult(
    val content: String,
    val reasoning: String,
    val images: List<String>,
    val stats: Stats,
    val reasoningMs: Long,
    val citations: List<com.vickvam.lumi.data.WebCitation> = emptyList(),
    val usedWeb: Boolean = false,
)

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(10, TimeUnit.MINUTES)
        .build()
    val JSON = "application/json; charset=utf-8".toMediaType()
}

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull

/** Klien untuk semua provider yang kompatibel dengan OpenAI (OpenRouter, SinarCloud, dll). */
object LlmClient {

    fun isOpenRouter(p: Provider) = p.baseUrl.contains("openrouter", ignoreCase = true)

    private fun url(p: Provider, path: String) = p.baseUrl.trimEnd('/') + path

    suspend fun fetchModels(p: Provider, apiKey: String): List<ModelInfo> = withContext(Dispatchers.IO) {
        if (p.isPlan) return@withContext PlanResponses.models(p.id)
        val req = Request.Builder().url(url(p, "/models"))
            .header("Authorization", "Bearer $apiKey")
            .get().build()
        Http.client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException("Gagal mengambil model (${resp.code}): ${body.take(300)}", resp.code)
            val root = LumiJson.parseToJsonElement(body)
            val arr: JsonArray = when (root) {
                is JsonArray -> root
                is JsonObject -> (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: JsonArray(emptyList())
                else -> JsonArray(emptyList())
            }
            arr.mapNotNull { el ->
                val o = el.obj() ?: return@mapNotNull null
                val id = o["id"].str() ?: return@mapNotNull null
                val params = (o["supported_parameters"] as? JsonArray)?.mapNotNull { it.str() }
                val arch = o["architecture"].obj()
                val inMods = (arch?.get("input_modalities") as? JsonArray)?.mapNotNull { it.str() } ?: emptyList()
                val outMods = (arch?.get("output_modalities") as? JsonArray)?.mapNotNull { it.str() } ?: emptyList()
                val modality = arch?.get("modality").str().orEmpty()
                val pricing = o["pricing"].obj()
                ModelInfo(
                    id = id,
                    name = o["name"].str() ?: id,
                    contextLength = o["context_length"].int()
                        ?: o["context_window"].int()
                        ?: o["top_provider"].obj()?.get("context_length").int(),
                    supportsReasoning = params?.let { "reasoning" in it || "reasoning_effort" in it || "include_reasoning" in it },
                    inputImage = "image" in inMods || modality.substringBefore("->").contains("image"),
                    inputFile = "file" in inMods,
                    outputImage = "image" in outMods || modality.substringAfter("->", "").contains("image"),
                    promptPrice = pricing?.get("prompt").num(),
                    completionPrice = pricing?.get("completion").num(),
                    cacheReadPrice = pricing?.get("input_cache_read").num(),
                )
            }.sortedBy { it.name.lowercase() }
        }
    }

    /**
     * Mengirim percakapan dengan streaming SSE.
     * [messages] sudah dalam format OpenAI (role + content string/array).
     */
    suspend fun streamChat(
        p: Provider,
        apiKey: String,
        model: ModelInfo?,
        modelId: String,
        messages: List<JsonObject>,
        effort: String,
        webSearch: Boolean = false,
        onDelta: (StreamDelta) -> Unit,
    ): ChatResult = withContext(Dispatchers.IO) {
        NativeWeb.checkModel(modelId)
        val route = NativeWeb.route(p, modelId)
        if (p.isPlan || webSearch && (route == NativeWeb.OPENAI || route == NativeWeb.XAI))
            return@withContext PlanResponses.stream(p, apiKey, modelId, messages,
                if (model?.supportsReasoning == true) effort else "default", webSearch, onDelta)
        if (route == NativeWeb.SONAR && !webSearch)
            throw ApiException("Sonar memiliki pencarian bawaan. Aktifkan web atau pilih model lain.")
        val openRouter = isOpenRouter(p)
        val body = buildJsonObject {
            put("model", modelId)
            put("messages", JsonArray(messages))
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            if (openRouter) put("usage", buildJsonObject { put("include", true) })
            if (model?.outputImage == true) {
                put("modalities", JsonArray(listOf(JsonPrimitive("image"), JsonPrimitive("text"))))
            }
            if (effort != "default" && model?.supportsReasoning == true) {
                if (openRouter) put("reasoning", buildJsonObject { put("effort", effort) })
                else put("reasoning_effort", effort)
            }
        }
        val req = Request.Builder().url(url(p, "/chat/completions"))
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .header("HTTP-Referer", "https://github.com/vickvam/LumiAssistant")
            .header("X-Title", "Lumi Assistant")
            .post(body.toString().toRequestBody(Http.JSON))
            .build()

        val call = Http.client.newCall(req)
        val job = currentCoroutineContext()[Job]
        val handle = job?.invokeOnCompletion { if (it != null) call.cancel() }

        val start = System.currentTimeMillis()
        var firstToken = 0L
        var lastToken = 0L
        var reasoningStart = 0L
        var reasoningEnd = 0L
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val images = mutableListOf<String>()
        val sources = linkedMapOf<String, String>()
        fun recordSource(raw: String?, title: String? = null) {
            val url = raw?.toHttpUrlOrNull() ?: return
            if (url.username.isEmpty() && url.password.isEmpty() && sources.size < 30)
                sources[url.toString()] = title?.takeIf { it.isNotBlank() } ?: sources[url.toString()] ?: url.host
        }
        var usage: JsonObject? = null
        // Untuk model yang menaruh pikirannya di dalam tag <think>...</think>
        var inThink = false
        var thinkChecked = false
        val pending = StringBuilder()

        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw ApiException(parseError(err) ?: "HTTP ${resp.code}: ${err.take(400)}", resp.code)
                }
                val source = resp.body!!.source()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue
                    val obj = try { LumiJson.parseToJsonElement(data).jsonObject } catch (e: Exception) { continue }
                    obj["error"].obj()?.let { e -> throw ApiException(e["message"].str() ?: e.toString()) }
                    obj["usage"].obj()?.let { usage = it }
                    if (route == NativeWeb.SONAR) {
                        (obj["citations"] as? JsonArray)?.forEach { recordSource(it.str()) }
                        (obj["search_results"] as? JsonArray)?.forEach {
                            recordSource(it.obj()?.get("url").str(), it.obj()?.get("title").str())
                        }
                    }
                    val choice = (obj["choices"] as? JsonArray)?.firstOrNull().obj() ?: continue
                    val delta = choice["delta"].obj() ?: choice["message"].obj() ?: continue
                    if (route == NativeWeb.SONAR) {
                        (delta["annotations"] as? JsonArray)?.forEach {
                            val c = it.obj()?.get("url_citation").obj() ?: return@forEach
                            recordSource(c["url"].str(),c["title"].str())
                        }
                    }
                    val now = System.currentTimeMillis()

                    var dReason = (delta["reasoning"].str() ?: "") + (delta["reasoning_content"].str() ?: "")
                    if (dReason.isEmpty()) {
                        (delta["reasoning_details"] as? JsonArray)?.forEach { d ->
                            dReason += d.obj()?.get("text").str() ?: d.obj()?.get("summary").str() ?: ""
                        }
                    }
                    var dContent = delta["content"].str() ?: ""
                    val dImages = (delta["images"] as? JsonArray)?.mapNotNull {
                        it.obj()?.get("image_url").obj()?.get("url").str()
                    } ?: emptyList()

                    // Deteksi tag <think>
                    if (dContent.isNotEmpty()) {
                        pending.append(dContent)
                        dContent = ""
                        val buf = pending.toString()
                        if (!thinkChecked) {
                            val trimmed = buf.trimStart()
                            if (trimmed.length < 7 && "<think>".startsWith(trimmed)) {
                                // tunggu data berikutnya
                            } else {
                                thinkChecked = true
                                if (trimmed.startsWith("<think>")) {
                                    inThink = true
                                    pending.setLength(0)
                                    pending.append(trimmed.removePrefix("<think>"))
                                }
                            }
                        }
                        if (thinkChecked) {
                            val cur = pending.toString()
                            if (inThink) {
                                val end = cur.indexOf("</think>")
                                if (end >= 0) {
                                    dReason += cur.substring(0, end)
                                    dContent = cur.substring(end + 8).trimStart()
                                    inThink = false
                                } else {
                                    dReason += cur
                                }
                            } else {
                                dContent = cur
                            }
                            pending.setLength(0)
                        }
                    }

                    if (dReason.isNotEmpty()) {
                        if (reasoningStart == 0L) reasoningStart = now
                        reasoningEnd = now
                        reasoning.append(dReason)
                    }
                    if (dContent.isNotEmpty() || dReason.isNotEmpty() || dImages.isNotEmpty()) {
                        if (firstToken == 0L) firstToken = now
                        lastToken = now
                    }
                    if (dContent.isNotEmpty()) content.append(dContent)
                    images += dImages
                    if (dContent.isNotEmpty() || dReason.isNotEmpty() || dImages.isNotEmpty()) {
                        onDelta(StreamDelta(dContent, dReason, dImages))
                    }
                }
                if (pending.isNotEmpty()) {
                    val rest = pending.toString()
                    if (inThink) reasoning.append(rest) else content.append(rest)
                    onDelta(if (inThink) StreamDelta(reasoning = rest) else StreamDelta(content = rest))
                }
            }
        } finally {
            handle?.dispose()
        }

        val end = System.currentTimeMillis()
        val u = usage
        val promptTokens = u?.get("prompt_tokens").int() ?: estimateTokens(messages.toString())
        val completionTokens = u?.get("completion_tokens").int() ?: estimateTokens(content.toString() + reasoning)
        val cached = u?.get("prompt_tokens_details").obj()?.get("cached_tokens").int()
            ?: u?.get("cache_read_input_tokens").int() ?: 0
        val reasoningTokens = u?.get("completion_tokens_details").obj()?.get("reasoning_tokens").int()
            ?: if (reasoning.isNotEmpty() && u == null) estimateTokens(reasoning.toString()) else 0
        val streamMs = lastToken - firstToken
        val genMs = if (firstToken > 0 && streamMs >= 500) streamMs else (end - (if (firstToken > 0) firstToken else start))
        val genSeconds = genMs.coerceAtLeast(250) / 1000.0
        val cost = u?.get("cost").num() ?: model?.let { m ->
            val pp = m.promptPrice; val cp = m.completionPrice
            if (pp == null || cp == null) null
            else (promptTokens - cached).coerceAtLeast(0) * pp + cached * (m.cacheReadPrice ?: pp) + completionTokens * cp
        }
        ChatResult(
            content = content.toString(),
            reasoning = reasoning.toString(),
            images = images,
            usedWeb = sources.isNotEmpty(),
            citations = sources.entries.mapIndexed { index, entry ->
                val marker = "[${index+1}]"
                val pos = content.indexOf(marker)
                WebCitation(entry.key, entry.value, if (pos >= 0) pos + marker.length else content.length)
            }.sortedBy { it.end },
            reasoningMs = if (reasoningStart > 0) reasoningEnd - reasoningStart else 0,
            stats = Stats(
                input = promptTokens,
                output = completionTokens,
                reasoning = reasoningTokens,
                cached = cached,
                tps = completionTokens / genSeconds,
                ttftMs = if (firstToken > 0) firstToken - start else 0,
                durationMs = end - start,
                cost = cost,
            ),
        )
    }

    /** Cek apakah model benar-benar mendukung effort/reasoning dengan permintaan uji kecil. */
    suspend fun probeReasoning(p: Provider, apiKey: String, modelId: String): Boolean = withContext(Dispatchers.IO) {
        if (p.isPlan || NativeWeb.route(p, modelId) == NativeWeb.SONAR || modelId.contains(":online",true)) return@withContext false
        val body = buildJsonObject {
            put("model", modelId)
            put("messages", JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", "Jawab satu kata: halo") })))
            put("max_tokens", 64)
            put("stream", false)
            if (isOpenRouter(p)) put("reasoning", buildJsonObject { put("effort", "low") }) else put("reasoning_effort", "low")
        }
        val req = Request.Builder().url(url(p, "/chat/completions"))
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(Http.JSON)).build()
        try {
            Http.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext false
                val o = LumiJson.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val msg = (o["choices"] as? JsonArray)?.firstOrNull().obj()?.get("message").obj()
                val hasText = !msg?.get("reasoning").str().isNullOrBlank() || !msg?.get("reasoning_content").str().isNullOrBlank() ||
                    msg?.get("content").str()?.contains("<think>") == true
                val tokens = o["usage"].obj()?.get("completion_tokens_details").obj()?.get("reasoning_tokens").int() ?: 0
                hasText || tokens > 0
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun parseError(body: String): String? = try {
        val o = LumiJson.parseToJsonElement(body).jsonObject
        val e = o["error"]
        when (e) {
            is JsonObject -> e["message"].str()
            is JsonPrimitive -> e.contentOrNull
            else -> o["message"].str()
        }
    } catch (e: Exception) {
        null
    }

    fun estimateTokens(s: String): Int = (s.length / 3.5).toInt()
}

