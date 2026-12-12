package com.vickvam.lumi.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vickvam.lumi.LumiApp
import com.vickvam.lumi.MainActivity
import com.vickvam.lumi.R
import com.vickvam.lumi.api.GitHubClient
import com.vickvam.lumi.data.Message
import com.vickvam.lumi.data.MsgKind
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Satu tugas pantau GitHub Actions (build APK atau skill). */
data class WatchJob(
    val repo: String,
    val convId: String,
    val msgId: String,
    val kind: String,
    val skill: String?,
    val pushedAt: Long,
)

/** Logika pantau GitHub Actions yang dipakai bersama oleh Lumi (langsung) dan WorkManager (cadangan). */
object GitHubWatch {

    /** Apakah tugas ini masih menunggu (belum ada hasil yang diterapkan)? */
    fun pending(app: LumiApp, job: WatchJob): Boolean {
        val m = app.store.conversation(job.convId)?.messages?.firstOrNull { it.id == job.msgId } ?: return false
        return if (job.kind == "build") m.project?.status?.startsWith("⏳") == true else m.skillRun?.startsWith("⏳") == true
    }

    /** Cek sekali. Mengembalikan true bila tugas sudah selesai (hasil diterapkan atau sudah diterapkan sebelumnya). */
    suspend fun checkOnce(app: LumiApp, job: WatchJob): Boolean {
        if (!pending(app, job)) return true
        val store = app.store
        val token = store.githubToken
        val run = try { GitHubClient.latestRun(token, job.repo) } catch (e: Exception) { null } ?: return false
        val created = run.createdAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        if (created < job.pushedAt - 120_000L || run.status != "completed") return false
        val ok = run.conclusion == "success"
        val title = store.conversation(job.convId)?.title ?: "Lumi"
        if (job.kind == "build") {
            val apk = if (ok) GitHubClient.latestReleaseAssets(token, job.repo).firstOrNull { it.name.endsWith(".apk") } else null
            if (!claim(app, job)) return true
            store.editMessage(job.convId, job.msgId) { m ->
                m.copy(project = m.project?.copy(
                    status = if (ok && apk != null) "✅ Build berhasil, APK siap diunduh" else "❌ Build gagal. Cek log di GitHub Actions.",
                    apkUrl = apk?.downloadUrl,
                ))
            }
            store.persistConversation(job.convId)
            Notifier.notify(app, job.convId, if (ok) "APK siap diunduh" else "Build gagal", title)
        } else {
            val name = job.skill ?: "skill"
            var report = ""
            if (ok) {
                val asset = GitHubClient.latestReleaseAssets(token, job.repo).firstOrNull { it.name.endsWith(".md") }
                report = asset?.let { runCatching { GitHubClient.downloadText(it.downloadUrl) }.getOrNull() } ?: ""
            }
            if (!claim(app, job)) return true
            store.editMessage(job.convId, job.msgId) { m ->
                m.copy(skillRun = if (ok) "✅ $name selesai" else "❌ $name gagal (${run.htmlUrl ?: job.repo})")
            }
            if (report.isNotBlank()) {
                store.editConversation(job.convId) { c ->
                    c.copy(
                        messages = c.messages + Message(
                            role = "user", kind = MsgKind.TOOL_RESULT, authorRole = name,
                            content = "Hasil skill **$name** dari GitHub Actions:\n\n" + report.take(150_000),
                        ),
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }
            store.persistConversation(job.convId)
            if (report.isNotBlank()) {
                // AI langsung menjelaskan hasilnya; notifikasi muncul saat jawabannya selesai.
                app.runs.runWhenIdle(job.convId)
            } else {
                Notifier.notify(app, job.convId, "$name gagal", "Lihat log di GitHub Actions. ($title)")
            }
        }
        return true
    }

    private val claimed = mutableSetOf<String>()

    /** Pastikan hasil hanya diterapkan sekali walau dipantau dari dua tempat. */
    private fun claim(app: LumiApp, job: WatchJob): Boolean = synchronized(claimed) {
        if (job.msgId in claimed || !pending(app, job)) false else { claimed += job.msgId; true }
    }
}

/** Notifikasi hasil (jawaban selesai, build selesai, dll). Mengetuknya membuka percakapan terkait. */
object Notifier {
    const val CHANNEL = "lumi_results"

    fun createChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Jawaban & hasil GitHub", NotificationManager.IMPORTANCE_HIGH))
    }

    fun notify(ctx: Context, convId: String?, title: String, text: String) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("conv", convId)
        val code = (convId ?: "lumi").hashCode()
        val pi = PendingIntent.getActivity(ctx, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(ctx).notify(code, n)
    }
}

/** Cadangan: memantau GitHub Actions lewat WorkManager bila proses aplikasi sempat mati. */
class BuildWatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as LumiApp
        val job = WatchJob(
            repo = inputData.getString("repo") ?: return Result.failure(),
            convId = inputData.getString("conv") ?: return Result.failure(),
            msgId = inputData.getString("msg") ?: return Result.failure(),
            kind = inputData.getString("kind") ?: "build",
            skill = inputData.getString("skill"),
            pushedAt = inputData.getLong("pushedAt", 0L),
        )
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 8 * 60_000L) {
            if (GitHubWatch.checkOnce(app, job)) return Result.success()
            delay(20_000)
        }
        return if (runAttemptCount < 12) Result.retry() else Result.failure()
    }

    companion object {
        fun createChannel(ctx: Context) = Notifier.createChannel(ctx)

        fun enqueue(ctx: Context, job: WatchJob) {
            val req = OneTimeWorkRequestBuilder<BuildWatchWorker>()
                .setInputData(
                    workDataOf(
                        "repo" to job.repo, "conv" to job.convId, "msg" to job.msgId, "kind" to job.kind,
                        "skill" to job.skill, "pushedAt" to job.pushedAt,
                    )
                )
                .setInitialDelay(3, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("watch_${job.msgId}", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
