package com.vickvam.lumi.data

import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)

@Serializable
data class Provider(
    val id: String = newId(),
    val name: String,
    val baseUrl: String,
) {
    val isPlan: Boolean get() = id.startsWith("plan-")
}

@Serializable
data class ModelInfo(
    val id: String,
    val name: String = id,
    val contextLength: Int? = null,
    /** true = mendukung effort/reasoning, false = tidak, null = tidak diketahui (pakai bawaan) */
    val supportsReasoning: Boolean? = null,
    val inputImage: Boolean = false,
    val inputFile: Boolean = false,
    val outputImage: Boolean = false,
    val promptPrice: Double? = null,
    val completionPrice: Double? = null,
    val cacheReadPrice: Double? = null,
)

@Serializable
data class ModelRef(
    val providerId: String,
    val modelId: String,
)

@Serializable
data class TeamMember(
    val id: String = newId(),
    val roleId: String,
    val model: ModelRef? = null,
    val fallback: ModelRef? = null,
    /** "default", "low", "medium", "high" */
    val effort: String = "default",
    val customPrompt: String? = null,
)

@Serializable
data class TeamPreset(
    val id: String = newId(),
    val name: String,
    val members: List<TeamMember>,
)

@Serializable
data class Attachment(
    val name: String,
    val mime: String,
    val path: String,
    val size: Long,
) {
    val isImage: Boolean get() = mime.startsWith("image/")
    val isText: Boolean
        get() = mime.startsWith("text/") || mime in TEXT_MIMES ||
            TEXT_EXT.any { name.lowercase().endsWith(it) }
    val isPdf: Boolean get() = mime == "application/pdf" || name.lowercase().endsWith(".pdf")

    companion object {
        val TEXT_MIMES = setOf(
            "application/json", "application/xml", "application/javascript",
            "application/x-yaml", "application/yaml", "application/x-sh", "application/sql",
        )
        val TEXT_EXT = listOf(
            ".txt", ".md", ".kt", ".kts", ".java", ".py", ".js", ".ts", ".tsx", ".jsx", ".json",
            ".xml", ".html", ".css", ".csv", ".yml", ".yaml", ".gradle", ".c", ".cpp", ".h",
            ".go", ".rs", ".php", ".rb", ".swift", ".dart", ".sql", ".sh", ".toml", ".ini", ".log",
        )
    }
}

@Serializable
data class Stats(
    val input: Int = 0,
    val output: Int = 0,
    val reasoning: Int = 0,
    val cached: Int = 0,
    val tps: Double = 0.0,
    val ttftMs: Long = 0,
    val durationMs: Long = 0,
    val cost: Double? = null,
)

@Serializable
data class ProjectState(
    val fileCount: Int,
    val repo: String? = null,
    val status: String? = null,
    val apkUrl: String? = null,
    val isAndroid: Boolean = false,
)

object MsgKind {
    const val NORMAL = "normal"
    const val PLAN = "plan"
    const val MEMBER = "member"
    const val FINAL = "final"
    const val TOOL_RESULT = "tool_result"
    const val NOTE = "note"
}

@Serializable
data class WebCitation(val url: String, val title: String, val end: Int)

@Serializable
data class Message(
    val id: String = newId(),
    /** "user" atau "assistant" */
    val role: String,
    val kind: String = MsgKind.NORMAL,
    val authorRole: String? = null,
    val modelLabel: String? = null,
    val content: String = "",
    val reasoning: String = "",
    val reasoningMs: Long = 0,
    val streaming: Boolean = false,
    val liveTps: Double = 0.0,
    val attachments: List<Attachment> = emptyList(),
    val images: List<String> = emptyList(),
    val stats: Stats? = null,
    val error: String? = null,
    val project: ProjectState? = null,
    val gitSession: String? = null,
    val gitTrace: String = "",
    val skillRun: String? = null,
    val citations: List<WebCitation> = emptyList(),
    val usedWeb: Boolean = false,
    val webNotice: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class GitTarget(
    val repo: String,
    val branch: String,
    val mode: String = "read",
    val account: String,
    val providerId: String,
    val modelId: String,
    val session: String = newId(),
)

@Serializable
data class Conversation(
    val id: String = newId(),
    val title: String = "Percakapan baru",
    /** "solo" atau "team" */
    val mode: String = "solo",
    val members: List<TeamMember> = emptyList(),
    val messages: List<Message> = emptyList(),
    val summary: String? = null,
    val summarizedUpTo: Int = 0,
    val repo: String? = null,
    val activeSkills: List<String> = emptyList(),
    val git: GitTarget? = null,
    val autoTitled: Boolean = false,
    val webSearch: Boolean = true,
    val autoPublicWeb: Boolean = false,
    val directWeb: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class Skill(
    val id: String = newId(),
    val name: String,
    val description: String = "",
    val body: String,
    val sourceUrl: String,
    val workflow: String? = null,
    val activeByDefault: Boolean = false,
)

@Serializable
data class Settings(
    /** "system", "light", "dark" */
    val theme: String = "system",
    val summarizer: ModelRef? = null,
    val githubClientId: String = "",
    val githubLogin: String? = null,
    val lastSoloModel: ModelRef? = null,
)
