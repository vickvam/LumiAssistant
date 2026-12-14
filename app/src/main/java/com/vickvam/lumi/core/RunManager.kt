package com.vickvam.lumi.core

import android.app.Application
import com.vickvam.lumi.LumiApp
import com.vickvam.lumi.data.AppStore
import com.vickvam.lumi.work.BuildWatchWorker
import com.vickvam.lumi.work.ChatService
import com.vickvam.lumi.work.GitHubWatch
import com.vickvam.lumi.work.Notifier
import com.vickvam.lumi.work.WatchJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Menjalankan percakapan dan memantau GitHub di scope aplikasi (bukan layar), jadi pekerjaan
 * tidak berhenti saat aplikasi ditutup, HP terkunci, atau user pindah ke percakapan lain.
 * Selama ada pekerjaan, layanan latar (dengan notifikasi) menjaga aplikasi tetap hidup.
 */
class RunManager(private val app: Application, private val store: AppStore, private val engine: ChatEngine) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()
    private var watchers = 0

    private val _running = MutableStateFlow<Set<String>>(emptySet())
    val running = _running.asStateFlow()

    val errors = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Diisi oleh MainActivity: apakah aplikasi sedang terlihat, dan percakapan mana yang sedang dibuka. */
    @Volatile var inForeground = false
    @Volatile var openConversation: String? = null

    private fun updateService() {
        if (_running.value.isNotEmpty() || watchers > 0) ChatService.start(app) else ChatService.stop(app)
    }

    fun run(convId: String) {
        if (convId in _running.value) return
        val conv = store.conversation(convId) ?: return
        _running.update { it + convId }
        updateService()
        jobs[convId] = scope.launch {
            var ok = false
            try {
                if (conv.git != null) GitAgent(app, store).run(conv, conv.git)
                else if (conv.mode == "team") engine.runTeam(convId) else engine.runSolo(convId)
                ok = true
                if (conv.git == null) try { engine.maybeAutoTitle(convId) } catch (e: Exception) { if (e is CancellationException) throw e }
            } catch (e: CancellationException) {
                store.editConversation(convId, persist = true) { c ->
                    c.copy(messages = c.messages.map { if (it.streaming) it.copy(streaming = false, liveTps = 0.0) else it })
                }
            } catch (e: Exception) {
                errors.tryEmit(e.message ?: "Gagal")
                store.editConversation(convId, persist = true) { c ->
                    c.copy(messages = c.messages.map { if (it.streaming) it.copy(streaming = false, liveTps = 0.0, error = e.message) else it })
                }
            } finally {
                jobs.remove(convId)
                _running.update { it - convId }
                updateService()
            }
            if (ok && (!inForeground || openConversation != convId)) {
                val c = store.conversation(convId)
                val last = c?.messages?.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }
                Notifier.notify(
                    app, convId,
                    "✨ Jawaban siap: ${c?.title ?: "Lumi"}",
                    last?.content?.replace(Regex("[#*`>]"), "")?.trim()?.take(160) ?: "Ketuk untuk membuka percakapan.",
                )
            }
        }
    }

    /** Jalankan setelah giliran yang sedang berjalan selesai (dipakai saat laporan skill masuk). */
    fun runWhenIdle(convId: String) {
        scope.launch {
            while (convId in _running.value) delay(1000)
            delay(500)
            run(convId)
        }
    }

    fun stop(convId: String) {
        jobs[convId]?.cancel()
    }

    /** Pantau GitHub Actions langsung di aplikasi (cepat), dengan WorkManager sebagai cadangan. */
    fun watch(job: WatchJob) {
        BuildWatchWorker.enqueue(app, job)
        watchers++
        updateService()
        scope.launch {
            try {
                delay(20_000)
                val deadline = System.currentTimeMillis() + 60 * 60_000L
                while (System.currentTimeMillis() < deadline) {
                    if (GitHubWatch.checkOnce(app as LumiApp, job)) break
                    delay(15_000)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            } finally {
                watchers--
                updateService()
            }
        }
    }
}
