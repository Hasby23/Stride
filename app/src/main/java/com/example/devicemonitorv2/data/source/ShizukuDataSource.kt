package com.example.devicemonitorv2.data.source

import android.content.pm.PackageManager
import com.example.devicemonitorv2.domain.model.ShizukuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
        if (isListening) return
        isListening = true
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)

        if (Shizuku.pingBinder()) {
            _state.update { it.copy(isBinderAlive = true) }
            refreshPermission()
        }
    }

    override fun stopListening() {
        if (!isListening) return
        isListening = false
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
    }

    override fun checkConnection(): Boolean {
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!alive) {
            if (_state.value.isBinderAlive || _state.value.hasPermission) {
                _state.update { it.copy(isBinderAlive = false, hasPermission = false) }
            }
            return false
        }
        if (!_state.value.isBinderAlive) {
            _state.update { it.copy(isBinderAlive = true, lastError = null) }
            return refreshPermission()
        }
        return _state.value.hasPermission
    }

    override fun refreshPermission(): Boolean {
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!alive || Shizuku.isPreV11()) {
            _state.update { it.copy(isBinderAlive = alive, hasPermission = false) }
            return false
        }
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
        _state.update { it.copy(isBinderAlive = true, hasPermission = granted) }
        return granted
    }

    override fun requestPermission() {
        if (!Shizuku.pingBinder()) {
            _state.update {
                it.copy(
                    isBinderAlive = false,
                    hasPermission = false,
                    lastError = "Shizuku service is not running.",
                )
            }
            return
        }
        if (Shizuku.isPreV11()) {
            _state.update { it.copy(lastError = "Shizuku v11 or newer is required.") }
            return
        }
        try {
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } catch (e: Exception) {
            _state.update {
                it.copy(lastError = e.localizedMessage ?: "Failed to request Shizuku permission.")
            }
        }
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
                val exitCode = remote.waitFor()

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
                runCatching { process?.destroy() }
            }
        }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1001
    }
}
