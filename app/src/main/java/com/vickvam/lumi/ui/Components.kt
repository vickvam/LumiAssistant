package com.vickvam.lumi.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import com.vickvam.lumi.data.WebCitation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vickvam.lumi.data.ModelInfo
import com.vickvam.lumi.data.ModelRef
import com.vickvam.lumi.data.Stats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ------------------------------------------------------------------
// Markdown sederhana
// ------------------------------------------------------------------

private sealed class Block {
    data class Text(val text: String) : Block()
    data class Code(val header: String, val code: String) : Block()
}

private fun splitBlocks(src: String): List<Block> {
    val out = mutableListOf<Block>()
    var rest = src
    while (true) {
        val start = rest.indexOf("```")
        if (start < 0) { if (rest.isNotEmpty()) out += Block.Text(rest); break }
        if (start > 0) out += Block.Text(rest.substring(0, start))
        val afterFence = rest.substring(start + 3)
        val nl = afterFence.indexOf('\n')
        val header = if (nl >= 0) afterFence.substring(0, nl).trim() else afterFence.trim()
        val body = if (nl >= 0) afterFence.substring(nl + 1) else ""
        val end = body.indexOf("```")
        if (end < 0) { out += Block.Code(header, body); break }
        out += Block.Code(header, body.substring(0, end).trimEnd('\n'))
        rest = body.substring(end + 3).trimStart('\n')
    }
    return out
}

private fun styledLine(line: String, codeBg: Color): AnnotatedString = buildAnnotatedString {
    val regex = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\*[^*\\s][^*]*\\*)")
    var last = 0
    regex.findAll(line).forEach { m ->
        append(line.substring(last, m.range.first))
        val t = m.value
        when {
            t.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(t.removeSurrounding("**")) }
            t.startsWith("`") -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(t.removeSurrounding("`")) }
            else -> withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(t.removeSurrounding("*")) }
        }
        last = m.range.last + 1
    }
    append(line.substring(last))
}

private val sourceMarker = Regex("【([0-9]+)】")

@Composable
fun MarkdownText(text: String, color: Color = MaterialTheme.colorScheme.onSurface,
                 citations: List<WebCitation> = emptyList()) {
    val linkStyle = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline))
    fun inline(line: String, codeBg: Color): AnnotatedString {
        if (citations.isEmpty()) return styledLine(line, codeBg)
        val styled = styledLine(line, codeBg)
        return buildAnnotatedString {
            append(styled)
            sourceMarker.findAll(styled.text).forEach { marker ->
                val index = marker.groupValues[1].toIntOrNull() ?: return@forEach
                val source = citations.getOrNull(index - 1) ?: return@forEach
                addLink(LinkAnnotation.Url(source.url, linkStyle), marker.range.first, marker.range.last + 1)
            }
        }
    }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val clipboard = LocalClipboardManager.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        splitBlocks(text).forEach { b ->
            when (b) {
                is Block.Text -> {
                    val lines = b.text.trim('\n').lines()
                    if (lines.any { it.isNotBlank() }) SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            lines.forEach { raw ->
                                val l = raw.trimEnd()
                                when {
                                    l.startsWith("### ") -> Text(inline(l.removePrefix("### "), codeBg), color = color, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    l.startsWith("## ") -> Text(inline(l.removePrefix("## "), codeBg), color = color, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                                    l.startsWith("# ") -> Text(inline(l.removePrefix("# "), codeBg), color = color, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                    l.trimStart().startsWith("- ") || l.trimStart().startsWith("* ") ->
                                        Text(inline("•  " + l.trimStart().drop(2), codeBg), color = color, modifier = Modifier.padding(start = 6.dp))
                                    l.isBlank() -> Spacer(Modifier.size(4.dp))
                                    else -> Text(inline(l, codeBg), color = color, lineHeight = 21.sp)
                                }
                            }
                        }
                    }
                }
                is Block.Code -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(codeBg)
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            b.header.removePrefix("file:").ifEmpty { "kode" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { clipboard.setText(AnnotatedString(b.code)) }) { Text("Salin", fontSize = 12.sp) }
                    }
                    SelectionContainer {
                        Text(
                            b.code,
                            fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
                            color = color,
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------
// Kotak pikiran model
// ------------------------------------------------------------------

@Composable
fun ThinkingBox(reasoning: String, thinkingNow: Boolean, ms: Long, liveTps: Double = 0.0, onExpand: () -> Unit = {}) {
    var expanded by remember { mutableStateOf(false) }
    val secs = ms / 1000
    val shape = RoundedCornerShape(14.dp)
    if (!thinkingNow) {
        // Jawaban sudah ada: pikiran disembunyikan, ketuk untuk membuka
        Column(
            Modifier.fillMaxWidth().clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "💭 Proses berpikir" + (if (secs > 0) " · ${secs} dtk" else ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(if (expanded) "Sembunyikan ▴" else "Lihat ▾", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
            if (expanded) {
                Spacer(Modifier.size(6.dp))
                SelectionContainer {
                    Text(
                        reasoning.trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                    )
                }
            }
        }
        return
    }
    // Sedang berpikir: tampilkan pikiran secara live
    val long = reasoning.length > 300 || reasoning.count { it == '\n' } > 4
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.horizontalGradient(listOf(LumiColors.Blue.copy(alpha = 0.16f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                "Berpikir…" + (if (secs > 0) " ${secs} dtk" else "") + (if (liveTps > 0) String.format(" · %.1f tok/dtk", liveTps) else ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.size(4.dp))
        Text(
            if (!expanded && long) "…" + reasoning.takeLast(300) else reasoning.trim(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 5,
            overflow = TextOverflow.Ellipsis,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
        )
        if (long) {
            TextButton(onClick = { expanded = !expanded; if (expanded) onExpand() }, modifier = Modifier.padding(top = 4.dp)) {
                Text(if (expanded) "Lihat lebih sedikit" else "Lihat lebih banyak", fontSize = 12.sp)
            }
        }
    }
}

// ------------------------------------------------------------------
// Statistik token
// ------------------------------------------------------------------

fun fmtK(n: Int): String = if (n >= 1000) String.format("%.1fk", n / 1000.0) else n.toString()

fun fmtCost(c: Double): String = if (c < 0.01) String.format("$%.5f", c) else String.format("$%.3f", c)

@Composable
fun StatsRow(s: Stats) {
    val parts = buildList {
        add("↑${fmtK(s.input)}")
        add("↓${fmtK(s.output)}")
        if (s.reasoning > 0) add("🧠${fmtK(s.reasoning)}")
        if (s.cached > 0) add("⚡${fmtK(s.cached)}")
        add(String.format("%.0f tok/s", s.tps))
        if (s.ttftMs > 0) add(String.format("%.1fs", s.ttftMs / 1000.0))
        s.cost?.let { add(if (it == 0.0) "gratis" else fmtCost(it)) }
    }
    // Ukuran huruf mengecil otomatis sampai semuanya muat dalam satu baris.
    var size by remember(parts) { mutableStateOf(10f) }
    Text(
        parts.joinToString(" · "),
        fontSize = size.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        modifier = Modifier.fillMaxWidth(),
        onTextLayout = { r -> if (r.hasVisualOverflow && size > 6.5f) size -= 0.5f },
    )
}

// ------------------------------------------------------------------
// Gambar lokal
// ------------------------------------------------------------------

@Composable
fun LocalImage(path: String, modifier: Modifier = Modifier, maxPx: Int = 1080, crop: Boolean = false, keepRatio: Boolean = true) {
    var bmp by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    val ratio = remember(path) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth > 0 && o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else 1f
    }
    val sized = if (crop || !keepRatio) modifier else modifier.aspectRatio(ratio.coerceIn(0.4f, 3f))
    LaunchedEffect(path) {
        bmp = withContext(Dispatchers.IO) {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, opts)
                var sample = 1
                while (opts.outWidth / sample > maxPx || opts.outHeight / sample > maxPx) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    val b = bmp
    if (b != null) {
        Image(b, contentDescription = File(path).name, modifier = sized, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
    } else {
        Box(sized.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}

// ------------------------------------------------------------------
// Pemilih model
// ------------------------------------------------------------------

@Composable
fun ModelBadges(m: ModelInfo) {
    val items = buildList {
        if (m.supportsReasoning == true) add("🧠 effort")
        if (m.inputImage) add("👁 baca gambar")
        if (m.outputImage) add("🎨 buat gambar")
        m.contextLength?.let { add("${it / 1000}k ctx") }
        m.promptPrice?.let { p -> if (p == 0.0) add("gratis") }
    }
    if (items.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach {
                Text(
                    it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@Composable
fun ModelPickerDialog(
    vm: MainViewModel,
    title: String,
    allowNone: Boolean = false,
    onPick: (ModelRef?) -> Unit,
    onDismiss: () -> Unit,
) {
    val providers by vm.store.providers.collectAsState()
    val models by vm.store.models.collectAsState()
    val busy by vm.busy.collectAsState()
    var pid by remember { mutableStateOf(providers.firstOrNull()?.id) }
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("all") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (providers.isEmpty()) {
                    Text("Belum ada provider. Tambahkan dulu di menu Provider (OpenRouter, SinarCloud, dll).")
                    return@Column
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    providers.forEach { p ->
                        FilterChip(selected = pid == p.id, onClick = { pid = p.id }, label = { Text(p.name) })
                    }
                }
                OutlinedTextField(
                    query, { query = it }, singleLine = true, placeholder = { Text("Cari model…") },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
                val all = models[pid].orEmpty()
                val cats = listOf(
                    "all" to "Semua (${all.size})",
                    "imggen" to "🎨 Buat gambar (${all.count { it.outputImage }})",
                    "vision" to "👁 Baca gambar (${all.count { it.inputImage }})",
                    "reason" to "🧠 Effort (${all.count { it.supportsReasoning == true }})",
                    "free" to "🆓 Gratis (${all.count { it.promptPrice == 0.0 && it.completionPrice == 0.0 }})",
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    cats.forEach { (k, label) ->
                        FilterChip(selected = cat == k, onClick = { cat = k }, label = { Text(label, fontSize = 12.sp) })
                    }
                }
                val list = all.filter {
                    (query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true)) && when (cat) {
                        "imggen" -> it.outputImage
                        "vision" -> it.inputImage
                        "reason" -> it.supportsReasoning == true
                        "free" -> it.promptPrice == 0.0 && it.completionPrice == 0.0
                        else -> true
                    }
                }.sortedByDescending { if (cat == "all") (if (it.outputImage) 1 else 0) else 0 }
                if (cat == "all" && list.any { it.outputImage }) {
                    Text("Model pembuat gambar ditampilkan paling atas", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (models[pid].isNullOrEmpty()) {
                    val loading = "models_$pid" in busy
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (loading) CircularProgressIndicator() else {
                            Text("Daftar model belum diambil.")
                            TextButton(onClick = { pid?.let { vm.refreshModels(it) } }) { Text("Ambil daftar model") }
                        }
                    }
                } else {
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        if (allowNone) item {
                            Text(
                                "— Tanpa model —",
                                modifier = Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HorizontalDivider()
                        }
                        items(list, key = { it.id }) { m ->
                            Column(
                                Modifier.fillMaxWidth().clickable { onPick(ModelRef(pid!!, m.id)) }.padding(vertical = 8.dp)
                            ) {
                                Text(m.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(m.id, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.size(2.dp))
                                ModelBadges(m)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}

@Composable
fun EffortSelector(info: ModelInfo?, value: String, checking: Boolean = false, onChange: (String) -> Unit) {
    if (info == null) return
    if (checking) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
            Spacer(Modifier.width(6.dp))
            Text("Memeriksa dukungan effort…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    if (info.supportsReasoning == true) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Effort", style = MaterialTheme.typography.labelMedium)
            listOf("default" to "Bawaan", "low" to "Low", "medium" to "Medium", "high" to "High").forEach { (k, label) ->
                FilterChip(selected = value == k, onClick = { onChange(k) }, label = { Text(label, fontSize = 12.sp) })
            }
        }
    } else {
        Text(
            "Model ini tidak punya pengaturan effort",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp), glassColor(), glassBorder()).padding(16.dp)
    ) { content() }
}

// ------------------------------------------------------------------
// Pemilih skill per percakapan (bisa banyak, bisa dilepas)
// ------------------------------------------------------------------

@Composable
fun SkillSelector(skills: List<com.vickvam.lumi.data.Skill>, selected: List<String>, onChange: (List<String>) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val chosen = skills.filter { it.id in selected }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (chosen.isEmpty()) {
            Text("Belum ada skill dipilih.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        chosen.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (s.workflow != null) "⚙️" else "🧩", fontSize = 16.sp)
                Spacer(Modifier.width(10.dp))
                Text(
                    s.name, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                        .clickable { onChange(selected - s.id) },
                    contentAlignment = Alignment.Center,
                ) { Text("✕", color = MaterialTheme.colorScheme.error, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            }
        }
        if (skills.isEmpty()) {
            Text("Belum ada skill terpasang. Pasang dulu dari menu Skill di beranda.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (chosen.size < skills.size) {
            TextButton(onClick = { picking = true }) { Text("＋ Tambah skill") }
        }
    }
    if (picking) {
        val temp = remember { androidx.compose.runtime.mutableStateListOf<String>() }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Pilih skill") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    skills.filter { it.id !in selected }.forEach { s ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .clickable { if (s.id in temp) temp.remove(s.id) else temp.add(s.id) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Checkbox(checked = s.id in temp, onCheckedChange = { on -> if (on) temp.add(s.id) else temp.remove(s.id) })
                            Column(Modifier.weight(1f)) {
                                Text(s.name + if (s.workflow != null) "  ⚙️" else "", fontWeight = FontWeight.Medium)
                                if (s.description.isNotBlank()) Text(
                                    s.description, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onChange(selected + temp); picking = false }, enabled = temp.isNotEmpty()) { Text("Tambah (${temp.size})") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Batal") } },
        )
    }
}
