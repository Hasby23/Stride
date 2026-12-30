package com.stride.monitor.data.source

import android.content.pm.PackageManager
import com.stride.monitor.domain.model.ShizukuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess

interface ShizukuDataSource {
    val state: StateFlow<ShizukuState>
    fun startListening()
    fun stopListening()
    fun checkConnection(): Boolean
    fun refreshPermission(): Boolean
    fun requestPermission()
    suspend fun executeCommand(command: String): Result<String>
}

class DefaultShizukuDataSource : ShizukuDataSource {

    private val _state = MutableStateFlow(ShizukuState())
    override val state: StateFlow<ShizukuState> = _state.asStateFlow()

    @Volatile
    private var isListening = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        _state.update { it.copy(isBinderAlive = true, lastError = null) }
        refreshPermission()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        _state.update {
            it.copy(
                isBinderAlive = false,
                hasPermission = false,
            )
        }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                val granted = grantResult == PackageManager.PERMISSION_GRANTED
                _state.update { it.copy(hasPermission = granted, lastError = null) }
            }
        }

    override fun startListening() {
        synchronized(this) {
            if (isListening) return
            isListening = true
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }

        if (pingBinderSafely()) {
            _state.update { it.copy(isBinderAlive = true) }
            refreshPermission()
        }
    }

    override fun stopListening() {
        synchronized(this) {
            if (!isListening) return
            isListening = false
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        }
    }

    override fun checkConnection(): Boolean = refreshPermission()

    override fun refreshPermission(): Boolean {
        val alive = pingBinderSafely()
        if (!alive) {
            if (_state.value.isBinderAlive || _state.value.hasPermission) {
                _state.update { it.copy(isBinderAlive = false, hasPermission = false) }
            }
            return false
        }
        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        if (preV11) {
            _state.update { it.copy(isBinderAlive = true, hasPermission = false) }
            return false
        }
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        _state.update { current ->
            current.copy(
                isBinderAlive = true,
                hasPermission = granted,
                lastError = if (granted) null else current.lastError,
            )
        }
        return granted
    }

    override fun requestPermission() {
        if (!pingBinderSafely()) {
            _state.update {
                it.copy(
                    isBinderAlive = false,
                    hasPermission = false,
                    lastError = "Shizuku service is not running.",
                )
            }
            return
        }
        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        if (preV11) {
            _state.update { it.copy(lastError = "Shizuku v11 or newer is required.") }
            return
        }
        try {
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } catch (e: Throwable) {
            _state.update {
                it.copy(lastError = e.localizedMessage ?: "Failed to request Shizuku permission.")
            }
        }
    }

    private fun pingBinderSafely(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    @Suppress("DEPRECATION")
    override suspend fun executeCommand(command: String): Result<String> =
        withContext(Dispatchers.IO) {
            ensureActive()
            var process: ShizukuRemoteProcess? = null
            try {
                val remote = Shizuku.newProcess(arrayOf("sh", "-c", command), null, null)
                process = remote
                // Drain stdout/stderr concurrently; on cancellation destroy the process
                // right away so the blocking reads (and the caller) are released.
                val (output, error) = drainProcessStreams(
                    stdout = remote.inputStream,
                    stderr = remote.errorStream,
                    abort = { remote.destroy() },
                )
                ensureActive()
                val exitCode = awaitProcessExit(remote)

                if (exitCode == 0 || output.isNotBlank()) {
                    Result.success(output)
                } else {
                    Result.failure(
                        IllegalStateException(
                            error.ifBlank { "Command failed with exit code $exitCode" },
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                try {
                    process?.destroy()
                } catch (_: Throwable) {
                }
            }
        }

    private suspend fun awaitProcessExit(process: ShizukuRemoteProcess): Int = coroutineScope {
        val waitDeferred = async(Dispatchers.IO) {
            process.waitFor()
        }
        try {
            waitDeferred.await()
        } catch (t: Throwable) {
            try {
                process.destroy()
            } catch (_: Throwable) {
            }
            throw t
        }
    }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1001
    }
}
