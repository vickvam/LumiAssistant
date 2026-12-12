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

    suspend fun install(url: String, token: String?): List<Skill> {
        val loc = parse(url)
        val dir = if (loc.path.lowercase().endsWith(".md")) loc.path.substringBeforeLast('/', "") else loc.path
        val items = GitHubClient.listContents(token, loc.owner, loc.repo, dir, loc.ref)
        val result = mutableListOf<Skill>()
        if (items.any { it.name.equals("SKILL.md", true) }) {
            result += installDir(loc, items, url)
        } else {
            // cari di folder skills/*
            val skillsDirs = listOf("skills", ".claude/skills", "$dir/skills".trim('/')).distinct()
            for (sd in skillsDirs) {
                val sub = try { GitHubClient.listContents(token, loc.owner, loc.repo, sd, loc.ref) } catch (e: Exception) { continue }
                for (d in sub.filter { it.type == "dir" }) {
                    val inner = try { GitHubClient.listContents(token, loc.owner, loc.repo, d.path, loc.ref) } catch (e: Exception) { continue }
                    if (inner.any { it.name.equals("SKILL.md", true) }) result += installDir(loc, inner, url)
                }
                if (result.isNotEmpty()) break
            }
        }
        if (result.isEmpty()) throw ApiException("Tidak menemukan SKILL.md di URL tersebut.")
        return result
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
