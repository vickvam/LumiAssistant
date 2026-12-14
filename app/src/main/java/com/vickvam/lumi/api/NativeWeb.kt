package com.vickvam.lumi.api

import com.vickvam.lumi.data.Provider
import com.vickvam.lumi.data.Conversation

/** Explicit provider routes only. Never attach an aggregator search plugin or an :online suffix. */
internal enum class NativeWeb(val label: String) {
    PLAN("ChatGPT"), OPENAI("OpenAI API"), XAI("xAI"), SONAR("Sonar"), NONE("Tidak terverifikasi");

    fun enabled(c: Conversation): Boolean = this != NONE && c.webSearch &&
        (this == PLAN || this == SONAR || c.apiWeb)

    companion object {
        private val openAI = Regex("""(?:gpt-4\.1(?:-mini)?|gpt-[56](?:\.\d+)?(?:-(?:mini|pro|astra|sol|hydrogen|neon))?|o3(?:-pro)?|o4-mini)(?:-\d{4}-\d{2}-\d{2})?""")
        private val grok = Regex("""grok-4(?:\.\d+)?(?:-(?:fast|reasoning|non-reasoning|latest|\d{4}))*(?:-\d{2}-\d{2})?""")
        private val sonar = setOf("sonar", "sonar-pro", "sonar-reasoning", "sonar-reasoning-pro", "sonar-deep-research")

        fun route(p: Provider?, model: String): NativeWeb {
            if (p == null) return NONE
            if (p.isPlan) return PLAN
            return when (p.baseUrl.trimEnd('/')) {
                "https://api.openai.com/v1" -> if (openAI.matches(model)) OPENAI else NONE
                "https://api.x.ai/v1" -> if (grok.matches(model)) XAI else NONE
                "https://api.perplexity.ai" -> if (model in sonar) SONAR else NONE
                "https://openrouter.ai/api/v1" -> if (model.startsWith("perplexity/") &&
                    model.substringAfter('/') in sonar) SONAR else NONE
                else -> NONE
            }
        }
        fun checkModel(model: String) {
            if (model.split(':').any { it.equals("online", ignoreCase = true) }) {
                throw ApiException("Varian :online dapat memakai mesin eksternal. Pilih model tanpa :online.")
            }
        }
    }
}
