package com.vickvam.lumi.core

import android.app.Application
import com.vickvam.lumi.data.AppStore
import com.vickvam.lumi.work.ChatService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Menjalankan percakapan di scope aplikasi (bukan layar), jadi jawaban
 * tidak terputus saat layar ditutup, HP terkunci, atau aplikasi ditinggal.
 */
class RunManager(private val app: Application, private val store: AppStore, private val engine: ChatEngine) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()

    private val _running = MutableStateFlow<Set<String>>(emptySet())
    val running = _running.asStateFlow()

    val errors = MutableSharedFlow<String>(extraBufferCapacity = 8)

    fun run(convId: String) {
        if (convId in _running.value) return
        val conv = store.conversation(convId) ?: return
        _running.update { it + convId }
        ChatService.start(app)
        jobs[convId] = scope.launch {
            try {
                if (conv.mode == "team") engine.runTeam(convId) else engine.runSolo(convId)
                try { engine.maybeAutoTitle(convId) } catch (e: Exception) { if (e is CancellationException) throw e }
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
                if (_running.value.isEmpty()) ChatService.stop(app)
            }
        }
    }

    fun stop(convId: String) {
        jobs[convId]?.cancel()
    }
}
