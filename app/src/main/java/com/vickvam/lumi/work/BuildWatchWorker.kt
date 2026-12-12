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

/** Memantau GitHub Actions di latar belakang dan memberi notifikasi saat selesai. */
class BuildWatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val store = (applicationContext as LumiApp).store
        val repo = inputData.getString("repo") ?: return Result.failure()
        val convId = inputData.getString("conv") ?: return Result.failure()
        val msgId = inputData.getString("msg") ?: return Result.failure()
        val kind = inputData.getString("kind") ?: "build"
        val skillName = inputData.getString("skill") ?: "skill"
        val pushedAt = inputData.getLong("pushedAt", 0L)
        val token = store.githubToken

        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 8 * 60_000L) {
            val run = try { GitHubClient.latestRun(token, repo) } catch (e: Exception) { null }
            val created = run?.createdAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
            if (run != null && created >= pushedAt - 120_000L && run.status == "completed") {
                val ok = run.conclusion == "success"
                if (kind == "build") {
                    val apk = if (ok) GitHubClient.latestReleaseAssets(token, repo).firstOrNull { it.name.endsWith(".apk") } else null
                    store.editMessage(convId, msgId) { m ->
                        m.copy(project = m.project?.copy(
                            status = if (ok && apk != null) "✅ Build berhasil — APK siap diunduh" else "❌ Build gagal. Cek log di GitHub Actions.",
                            apkUrl = apk?.downloadUrl,
                        ))
                    }
                    store.persistConversation(convId)
                    notify(
                        if (ok) "APK siap diunduh" else "Build gagal",
                        if (ok) "Proyek $repo selesai dibangun." else "Build $repo gagal. Buka Lumi untuk detail.",
                    )
                } else {
                    var report = ""
                    if (ok) {
                        val asset = GitHubClient.latestReleaseAssets(token, repo).firstOrNull { it.name.endsWith(".md") }
                        report = asset?.let { runCatching { GitHubClient.downloadText(it.downloadUrl) }.getOrNull() } ?: ""
                    }
                    store.editMessage(convId, msgId) { m ->
                        m.copy(skillRun = if (ok) "✅ $skillName selesai" else "❌ $skillName gagal (${run.htmlUrl ?: repo})")
                    }
                    if (report.isNotBlank()) {
                        store.editConversation(convId) { c ->
                            c.copy(
                                messages = c.messages + Message(
                                    role = "user", kind = MsgKind.TOOL_RESULT, authorRole = skillName,
                                    content = "Hasil skill **$skillName** dari GitHub Actions:\n\n" + report.take(150_000),
                                ),
                                updatedAt = System.currentTimeMillis(),
                            )
                        }
                    }
                    store.persistConversation(convId)
                    // Minta AI langsung menjelaskan hasilnya.
                    if (report.isNotBlank()) {
                        val app = applicationContext as LumiApp
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            kotlinx.coroutines.delay(1500)
                            app.runs.run(convId)
                        }
                    }
                    notify(
                        if (ok) "Hasil $skillName siap" else "$skillName gagal",
                        if (ok) "AI sedang menjelaskan hasilnya di percakapan." else "Lihat log di GitHub Actions.",
                    )
                }
                return Result.success()
            }
            delay(20_000)
        }
        return if (runAttemptCount < 12) Result.retry() else Result.failure()
    }

    private fun notify(title: String, text: String) {
        val ctx = applicationContext
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(ctx).notify((System.currentTimeMillis() % 100000).toInt(), n)
    }

    companion object {
        const val CHANNEL = "lumi_builds"

        fun createChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Build & skill GitHub", NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun enqueue(ctx: Context, repo: String, convId: String, msgId: String, kind: String, skill: String? = null) {
            val req = OneTimeWorkRequestBuilder<BuildWatchWorker>()
                .setInputData(
                    workDataOf(
                        "repo" to repo, "conv" to convId, "msg" to msgId, "kind" to kind,
                        "skill" to skill, "pushedAt" to System.currentTimeMillis(),
                    )
                )
                .setInitialDelay(30, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("watch_$msgId", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
