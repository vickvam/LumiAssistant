package com.vickvam.lumi.core

import com.vickvam.lumi.api.ApiException
import com.vickvam.lumi.api.GitHubClient
import com.vickvam.lumi.data.Skill

/** Memasang skill langsung dari URL GitHub (format SKILL.md, opsional lumi-workflow.yml). */
object SkillInstaller {
    const val REA_URL = "https://github.com/vickvam/LumiAssistant/tree/main/skills/rea"

    private data class Loc(val owner: String, val repo: String, val ref: String?, val path: String)

    private fun parse(url: String): Loc {
        val u = url.trim().removeSuffix("/").removeSuffix(".git")
        Regex("https?://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/?(.*)").matchEntire(u)?.let {
            val (o, r, ref, p) = it.destructured
            return Loc(o, r, ref, p)
        }
        Regex("https?://(?:www\\.)?github\\.com/([^/]+)/([^/]+)(?:/(?:tree|blob)/([^/]+)/?(.*))?").matchEntire(u)?.let {
            val (o, r, ref, p) = it.destructured
            return Loc(o, r, ref.ifEmpty { null }, p)
        }
        Regex("([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)").matchEntire(u)?.let {
            val (o, r) = it.destructured
            return Loc(o, r, null, "")
        }
        throw ApiException("URL tidak dikenali. Contoh: https://github.com/pemilik/repo")
    }

    /** Satu skill yang ditemukan di repo. */
    data class Candidate(val owner: String, val repo: String, val ref: String?, val dir: String) {
        val name: String get() = dir.substringAfterLast('/').ifEmpty { repo }
    }

    /** Cari semua SKILL.md di URL (termasuk folder tersembunyi seperti .agents/ dan .claude/). */
    suspend fun findCandidates(url: String, token: String?): List<Candidate> {
        val loc = parse(url)
        val dir = if (loc.path.lowercase().endsWith(".md")) loc.path.substringBeforeLast('/', "") else loc.path
        if (dir.isNotEmpty()) {
            val items = GitHubClient.listContents(token, loc.owner, loc.repo, dir, loc.ref)
            if (items.any { it.name.equals("SKILL.md", true) }) return listOf(Candidate(loc.owner, loc.repo, loc.ref, dir))
        }
        val paths = GitHubClient.treePaths(token, loc.owner, loc.repo, loc.ref)
            .filter { it.substringAfterLast('/').equals("SKILL.md", true) && "node_modules/" !in it }
            .map { it.substringBeforeLast('/', "") }
            .filter { dir.isEmpty() || it == dir || it.startsWith("$dir/") }
        if (paths.isEmpty()) throw ApiException("Tidak menemukan SKILL.md di repo tersebut.")
        fun priority(p: String): Int = when {
            p.isEmpty() -> 0
            p.startsWith("skills/") -> 1
            p.startsWith(".claude/") || p.startsWith(".claude-plugin/") -> 2
            p.startsWith(".agents/") -> 3
            else -> 4
        }
        val repoPrefix = loc.repo.lowercase() + "-"
        val all = paths.sortedWith(
            compareBy<String>({ priority(it) }, { it.substringAfterLast('/').lowercase().startsWith(repoPrefix) }, { it.length })
        ).distinctBy { it.substringAfterLast('/').ifEmpty { loc.repo } }
            .map { Candidate(loc.owner, loc.repo, loc.ref, it) }
        // Sembunyikan skill internal pengembang repo (mis. rea-bug-fix, rea-changelog-update):
        // skill untuk pemakai biasanya tidak berawalan nama repo dan bukan soal CI/rilis/bug.
        val devWords = listOf("bug-fix", "changelog", "release", "ci-", "-ci", "test", "audit", "contributing", "maintainer", "internal", "optimization")
        val userFacing = all.filter { c ->
            val n = c.name.lowercase()
            !n.startsWith(repoPrefix) && devWords.none { n.contains(it) }
        }
        return userFacing.ifEmpty { listOf(all.first()) }
    }

    suspend fun installCandidate(c: Candidate, token: String?, url: String): Skill {
        val items = GitHubClient.listContents(token, c.owner, c.repo, c.dir, c.ref)
        var skill = installDir(Loc(c.owner, c.repo, c.ref, c.dir), items, url)
        // Skill rea asli belum punya workflow Lumi: pasangkan workflow dari repo Lumi agar bisa jalan di GitHub Actions.
        if (skill.workflow == null && (skill.name == "reverse-engineer-anything" || skill.name == "rea")) {
            val wf = runCatching {
                GitHubClient.downloadText("https://raw.githubusercontent.com/vickvam/LumiAssistant/main/skills/rea/lumi-workflow.yml")
            }.getOrNull()
            if (wf != null) skill = skill.copy(workflow = wf)
        }
        return skill
    }

    suspend fun install(url: String, token: String?): List<Skill> {
        val c = findCandidates(url, token)
        return listOf(installCandidate(c.first(), token, url))
    }

    private suspend fun installDir(loc: Loc, items: List<GitHubClient.ContentItem>, url: String): Skill {
        val md = items.first { it.name.equals("SKILL.md", true) }
        val text = GitHubClient.downloadText(md.downloadUrl ?: throw ApiException("SKILL.md tidak bisa diunduh"))
        val wf = items.firstOrNull { it.name.equals("lumi-workflow.yml", true) || it.name.equals("lumi-workflow.yaml", true) }
            ?.downloadUrl?.let { GitHubClient.downloadText(it) }
        val (meta, body) = frontmatter(text)
        return Skill(
            name = meta["name"] ?: md.path.substringBeforeLast('/').substringAfterLast('/').ifEmpty { loc.repo },
            description = meta["description"] ?: "",
            body = body.trim(),
            sourceUrl = url,
            workflow = wf,
        )
    }

    fun frontmatter(text: String): Pair<Map<String, String>, String> {
        val lines = text.replace("\r\n", "\n").lines()
        if (lines.firstOrNull()?.trim() != "---") return emptyMap<String, String>() to text
        val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
        if (end < 0) return emptyMap<String, String>() to text
        val meta = mutableMapOf<String, String>()
        var currentKey: String? = null
        for (l in lines.subList(1, end + 1)) {
            val m = Regex("^([A-Za-z_-]+):\\s*(.*)$").matchEntire(l)
            if (m != null && !l.startsWith(" ")) {
                currentKey = m.groupValues[1]
                val v = m.groupValues[2].trim()
                meta[currentKey] = if (v == ">" || v == "|" || v == ">-" || v == "|-") "" else v.trim('"', '\'')
            } else if (currentKey != null && l.startsWith(" ")) {
                meta[currentKey] = (meta[currentKey].orEmpty() + " " + l.trim()).trim()
            }
        }
        return meta to lines.drop(end + 2).joinToString("\n")
    }
}
