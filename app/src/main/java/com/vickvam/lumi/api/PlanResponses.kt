package com.vickvam.lumi.api

import com.vickvam.lumi.data.LumiJson
import com.vickvam.lumi.data.ModelInfo
import com.vickvam.lumi.data.Stats
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.coroutines.resumeWithException

internal object PlanResponses {
    private fun request(id: String, path: String) = Request.Builder()
        .url(PlanAuth.API + path)
        .header("Authorization", "Bearer " + PlanAuth.access(id))

    private fun checkResponse(response: Response) {
        if (response.isSuccessful) return
        throw ApiException(when (response.code) {
            401, 403 -> "Periksa izin paket dan masuk kembali di Provider → ChatGPT."
            429 -> "Batas penggunaan ChatGPT tercapai. Periksa penggunaan atau coba lagi nanti."
            else -> "Permintaan ChatGPT gagal (HTTP ${response.code})."
        }, response.code)
    }

    fun models(id: String): List<ModelInfo> {
        val req = request(id, "/models").build()
        return PlanAuth.http.newCall(req).execute().use { response ->
            checkResponse(response)
            val root = LumiJson.parseToJsonElement(response.body!!.string()).jsonObject
            root.getValue("models").jsonArray.mapNotNull { item ->
                val m = item.jsonObject
                if (m["visibility"]?.jsonPrimitive?.content != "list") return@mapNotNull null
                val slug = m.getValue("slug").jsonPrimitive.content
                ModelInfo(
                    id = slug, name = m["display_name"]?.jsonPrimitive?.contentOrNull ?: slug,
                    contextLength = m["context_window"]?.jsonPrimitive?.intOrNull,
                    supportsReasoning = (m["supported_reasoning_levels"] as? JsonArray)?.isNotEmpty() == true,
                    inputImage = (m["input_modalities"] as? JsonArray)?.contains(JsonPrimitive("image")) == true,
                )
            }.also { check(it.isNotEmpty()) { "Tidak ada model yang tersedia untuk paket ini." } }
        }
    }

    internal fun body(model: String, messages: List<JsonObject>, effort: String) = buildJsonObject {
        put("model", model)
        put("stream", true)
        put("store", false)
        if (effort in listOf("low", "medium", "high")) putJsonObject("reasoning") { put("effort", effort) }
        putJsonArray("input") {
            for (message in messages) {
                val role = message.getValue("role").jsonPrimitive.content
                val content = message.getValue("content")
                addJsonObject {
                    put("role", if (role == "system") "developer" else role)
                    if (content is JsonArray) putJsonArray("content") {
                        for (element in content) {
                            val part = element.jsonObject
                            addJsonObject {
                                when (part.getValue("type").jsonPrimitive.content) {
                                    "text" -> {
                                        put("type", if (role == "assistant") "output_text" else "input_text")
                                        put("text", part.getValue("text"))
                                    }
                                    "image_url" -> {
                                        put("type", "input_image")
                                        put("image_url", part.getValue("image_url").jsonObject.getValue("url"))
                                    }
                                    else -> error("Lampiran belum didukung untuk ChatGPT.")
                                }
                            }
                        }
                    } else put("content", content)
                }
            }
        }
    }

    suspend fun stream(id: String, model: String, messages: List<JsonObject>, effort: String,
                       onDelta: (StreamDelta) -> Unit): ChatResult {
        val req = request(id, "/responses").header("Accept", "text/event-stream")
            .post(body(model, messages, effort).toString().toRequestBody(Http.JSON)).build()
        currentCoroutineContext().ensureActive()
        return suspendCancellableCoroutine { cont ->
            val call = PlanAuth.http.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    cont.resumeWith(runCatching {
                        response.use {
                            checkResponse(it)
                            consume(it, onDelta)
                        }
                    })
                }
            })
        }
    }

    private fun consume(response: Response, onDelta: (StreamDelta) -> Unit): ChatResult {
        val source = response.body!!.source()
        val start = android.os.SystemClock.elapsedRealtime()
        var first = 0L
        val text = StringBuilder()
        val reasoning = StringBuilder()
        while (true) {
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val data = line.substring(5).trim()
            if (data == "[DONE]") break
            if (data.isEmpty()) continue
            val event = LumiJson.parseToJsonElement(data).jsonObject
            when (val type = event["type"]?.jsonPrimitive?.content) {
                "response.output_text.delta", "response.refusal.delta", "response.reasoning_summary_text.delta" -> {
                    if (first == 0L) first = android.os.SystemClock.elapsedRealtime()
                    val delta = event.getValue("delta").jsonPrimitive.content
                    if (type == "response.reasoning_summary_text.delta") {
                        reasoning.append(delta)
                        onDelta(StreamDelta(reasoning = delta))
                    } else {
                        text.append(delta)
                        onDelta(StreamDelta(content = delta))
                    }
                }
                "response.completed" -> {
                    check(text.isNotEmpty()) { "ChatGPT tidak mengembalikan teks." }
                    val usage = event.getValue("response").jsonObject["usage"] as? JsonObject
                    val output = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull ?: LlmClient.estimateTokens(text.toString())
                    val end = android.os.SystemClock.elapsedRealtime()
                    val stats = Stats(
                        input = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: 0,
                        output = output,
                        cached = (usage?.get("input_tokens_details") as? JsonObject)?.get("cached_tokens")?.jsonPrimitive?.intOrNull ?: 0,
                        reasoning = (usage?.get("output_tokens_details") as? JsonObject)?.get("reasoning_tokens")?.jsonPrimitive?.intOrNull ?: 0,
                        ttftMs = first - start, durationMs = end - start,
                        tps = output * 1000.0 / (end - first).coerceAtLeast(250L),
                    )
                    return ChatResult(text.toString(), reasoning.toString(), emptyList(), stats, 0L)
                }
                "error", "response.failed", "response.incomplete" ->
                    throw ApiException("ChatGPT tidak menyelesaikan jawaban. Periksa model dan batas penggunaan.")
            }
        }
        throw ApiException("Koneksi ChatGPT terputus sebelum jawaban selesai.")
    }
}
