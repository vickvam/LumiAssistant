package com.vickvam.lumi.core

internal object GitPolicy {
    private val read = setOf("info", "tree", "read", "search", "branches", "commits", "commit",
        "issues", "issue", "comments", "prs", "pr", "diff", "reviews", "workflows", "runs", "jobs",
        "logs", "artifacts", "releases", "wait", "download")
    private val write = setOf("branch", "push", "revert", "create_issue", "edit_issue", "comment",
        "create_pr", "edit_pr", "review", "merge", "dispatch", "rerun", "cancel", "release", "upload")
    fun repo(s: String) = s.matches(Regex("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9_.-]{1,100}")) &&
        s.substringAfter('/') !in listOf(".", "..")
    fun branch(s: String) = s.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_./-]{0,199}")) &&
        ".." !in s && s.split('/').all { it.isNotEmpty() && !it.startsWith('.') && !it.endsWith('.') && !it.endsWith(".lock") }
    fun path(s: String): Boolean {
        if (s.length !in 1..512 || s.any { it.isISOControl() || it == '\\' }) return false
        return s.lowercase().split('/').none { it in setOf("", ".", "..", ".git", "id_rsa", "id_ed25519", "local.properties", ".npmrc", ".netrc") ||
            it.startsWith(".env") || it.endsWith(".jks") || it.endsWith(".keystore") ||
            it.endsWith(".pem") || it.endsWith(".p12") || it.endsWith(".key") }
    }
    enum class Decision { DENY, ASK, ALLOW }
    fun decide(mode: String, op: String, ref: String, defaultBranch: String, paths: List<String>, deleting: Boolean): Decision {
        if (mode !in setOf("read","ask","auto") || !branch(ref)) return Decision.DENY
        if (op == "download") return Decision.ASK
        if (op in read) return Decision.ALLOW
        if (op !in write || mode == "read" || paths.any { !path(it) }) return Decision.DENY
        val workspace = ref.startsWith("lumi/") && ref != defaultBranch
        if (mode == "auto" && workspace && op == "push" && !deleting && paths.isNotEmpty() &&
            paths.none { it.lowercase().startsWith(".github/") }) return Decision.ALLOW
        return Decision.ASK
    }
}
