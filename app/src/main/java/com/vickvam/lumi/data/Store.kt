package com.vickvam.lumi.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

val LumiJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = true
}

/** Menyimpan rahasia (API key, token GitHub) terenkripsi dengan Android Keystore. */
class SecureStore(context: Context) {
    private val prefs = context.getSharedPreferences("lumi_secure", Context.MODE_PRIVATE)
    private val alias = "lumi_master_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun put(name: String, value: String?) {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(name).apply(); return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(value.toByteArray())
        prefs.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? {
        val raw = prefs.getString(name, null) ?: return null
        return try {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(c.doFinal(bytes.copyOfRange(12, bytes.size)))
        } catch (e: Exception) {
            null
        }
    }
}

/** Penyimpanan lokal berbasis file JSON. Semua data tetap di HP. */
class AppStore(private val context: Context) {
    private val dir = File(context.filesDir, "store").apply { mkdirs() }
    private val convDir = File(dir, "conversations").apply { mkdirs() }
    private val modelDir = File(dir, "models").apply { mkdirs() }
    val secure = SecureStore(context)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _providers = MutableStateFlow(load("providers.json", emptyList<Provider>(), ListSerializer(Provider.serializer())))
    val providers: StateFlow<List<Provider>> = _providers.asStateFlow()

    private val _presets = MutableStateFlow(load("presets.json", emptyList<TeamPreset>(), ListSerializer(TeamPreset.serializer())))
    val presets: StateFlow<List<TeamPreset>> = _presets.asStateFlow()

    private val _skills = MutableStateFlow(load("skills.json", emptyList<Skill>(), ListSerializer(Skill.serializer())))
    val skills: StateFlow<List<Skill>> = _skills.asStateFlow()

    private val _settings = MutableStateFlow(load("settings.json", Settings(), Settings.serializer()))
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _conversations = MutableStateFlow(loadConversations())
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _models = MutableStateFlow<Map<String, List<ModelInfo>>>(loadModels())
    val models: StateFlow<Map<String, List<ModelInfo>>> = _models.asStateFlow()

    private fun <T> load(name: String, default: T, ser: kotlinx.serialization.KSerializer<T>): T = try {
        val f = File(dir, name)
        if (f.exists()) LumiJson.decodeFromString(ser, f.readText()) else default
    } catch (e: Exception) {
        default
    }

    private fun <T> save(name: String, value: T, ser: kotlinx.serialization.KSerializer<T>) {
        io.launch {
            synchronized(this@AppStore) {
                val f = File(dir, "$name.tmp")
                f.writeText(LumiJson.encodeToString(ser, value))
                f.renameTo(File(dir, name))
            }
        }
    }

    private fun loadConversations(): List<Conversation> =
        (convDir.listFiles() ?: emptyArray()).mapNotNull {
            try {
                LumiJson.decodeFromString(Conversation.serializer(), it.readText())
                    .let { c -> c.copy(messages = c.messages.map { m -> if (m.streaming) m.copy(streaming = false) else m }) }
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.updatedAt }

    private fun loadModels(): Map<String, List<ModelInfo>> =
        (modelDir.listFiles() ?: emptyArray()).mapNotNull {
            try {
                it.nameWithoutExtension to LumiJson.decodeFromString(ListSerializer(ModelInfo.serializer()), it.readText())
            } catch (e: Exception) {
                null
            }
        }.toMap()

    // ---------- Provider ----------
    fun upsertProvider(p: Provider, apiKey: String?) {
        _providers.update { list -> if (list.any { it.id == p.id }) list.map { if (it.id == p.id) p else it } else list + p }
        if (apiKey != null) secure.put("key_${p.id}", apiKey)
        save("providers.json", _providers.value, ListSerializer(Provider.serializer()))
    }

    fun deleteProvider(id: String) {
        _providers.update { it.filterNot { p -> p.id == id } }
        secure.put("key_$id", null)
        File(modelDir, "$id.json").delete()
        _models.update { it - id }
        save("providers.json", _providers.value, ListSerializer(Provider.serializer()))
    }

    fun apiKey(providerId: String): String = secure.get("key_$providerId") ?: ""

    fun setModels(providerId: String, list: List<ModelInfo>) {
        _models.update { it + (providerId to list) }
        io.launch {
            File(modelDir, "$providerId.json").writeText(LumiJson.encodeToString(ListSerializer(ModelInfo.serializer()), list))
        }
    }

    fun model(ref: ModelRef?): ModelInfo? =
        ref?.let { r -> _models.value[r.providerId]?.firstOrNull { it.id == r.modelId } }

    fun provider(id: String?): Provider? = _providers.value.firstOrNull { it.id == id }

    fun modelLabel(ref: ModelRef?): String {
        if (ref == null) return "(belum dipilih)"
        return model(ref)?.name ?: ref.modelId
    }

    // ---------- Preset ----------
    fun savePreset(p: TeamPreset) {
        _presets.update { list -> if (list.any { it.id == p.id }) list.map { if (it.id == p.id) p else it } else list + p }
        save("presets.json", _presets.value, ListSerializer(TeamPreset.serializer()))
    }

    fun deletePreset(id: String) {
        _presets.update { it.filterNot { p -> p.id == id } }
        save("presets.json", _presets.value, ListSerializer(TeamPreset.serializer()))
    }

    // ---------- Skill ----------
    fun saveSkill(s: Skill) {
        _skills.update { list ->
            val existing = list.firstOrNull { it.name == s.name }
            if (existing != null) list.map { if (it.name == s.name) s.copy(id = existing.id) else it } else list + s
        }
        save("skills.json", _skills.value, ListSerializer(Skill.serializer()))
    }

    fun deleteSkill(id: String) {
        _skills.update { it.filterNot { s -> s.id == id } }
        save("skills.json", _skills.value, ListSerializer(Skill.serializer()))
    }

    // ---------- Settings ----------
    fun updateSettings(f: (Settings) -> Settings) {
        _settings.update(f)
        save("settings.json", _settings.value, Settings.serializer())
    }

    var githubToken: String?
        get() = secure.get("github_token")
        set(v) = secure.put("github_token", v)

    // ---------- Conversation ----------
    fun conversation(id: String): Conversation? = _conversations.value.firstOrNull { it.id == id }

    fun upsertConversation(c: Conversation, persist: Boolean = true) {
        _conversations.update { list ->
            val others = list.filterNot { it.id == c.id }
            (listOf(c) + others).sortedByDescending { it.updatedAt }
        }
        if (persist) persistConversation(c.id)
    }

    /** Ubah percakapan secara atomik (aman dipanggil dari banyak coroutine). */
    fun editConversation(id: String, persist: Boolean = false, f: (Conversation) -> Conversation) {
        _conversations.update { list -> list.map { if (it.id == id) f(it) else it } }
        if (persist) persistConversation(id)
    }

    fun editMessage(convId: String, msgId: String, f: (Message) -> Message) {
        editConversation(convId) { c -> c.copy(messages = c.messages.map { if (it.id == msgId) f(it) else it }) }
    }

    fun persistConversation(id: String) {
        val c = conversation(id) ?: return
        io.launch {
            synchronized(this@AppStore) {
                File(convDir, "${c.id}.json").writeText(LumiJson.encodeToString(Conversation.serializer(), c))
            }
        }
    }

    fun deleteConversation(id: String) {
        val c = conversation(id)
        _conversations.update { it.filterNot { x -> x.id == id } }
        io.launch {
            File(convDir, "$id.json").delete()
            c?.messages?.forEach { m ->
                m.attachments.forEach { File(it.path).delete() }
                m.images.forEach { File(it).delete() }
            }
        }
    }

    fun mediaDir(): File = File(context.filesDir, "media").apply { mkdirs() }

    fun storageBytes(): Long = mediaDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
