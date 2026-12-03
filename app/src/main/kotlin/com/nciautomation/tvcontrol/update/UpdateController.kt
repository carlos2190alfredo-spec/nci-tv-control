package com.nciautomation.tvcontrol.update

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateState
    data class ReadyToInstall(val release: AppRelease, val apk: File) : UpdateState
    data class Error(val message: String, val release: AppRelease? = null) : UpdateState
}

/** Estado de actualización observable por la interfaz. */
class UpdateController(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val checker = UpdateChecker(context)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    /** true cuando la hoja de actualización debe mostrarse sobre la app. */
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible
    val currentVersion get() = checker.currentVersion
    private var job: Job? = null

    /** Al abrir la app: consulta en segundo plano (máx. cada 6 h) y avisa solo si hay versión nueva. */
    fun autoCheck() { if (checker.shouldAutoCheck()) check(manual = false) }

    fun check(manual: Boolean = true) {
        if (job?.isActive == true) return
        job = scope.launch {
            if (manual) _state.value = UpdateState.Checking
            checker.check()
                .onSuccess { r ->
                    when {
                        r == null -> { _state.value = if (manual) UpdateState.UpToDate else UpdateState.Idle }
                        !manual && checker.isDismissed(r.version) -> _state.value = UpdateState.Available(r)
                        else -> { _state.value = UpdateState.Available(r); _visible.value = true }
                    }
                }
                .onFailure { if (manual) _state.value = UpdateState.Error("No se pudo consultar: revisa tu conexión a internet") }
        }
    }

    fun show() { _visible.value = true }

    /** «Más tarde»: no vuelve a avisar sola de esta versión (sigue en Más › Actualizaciones). */
    fun later() {
        (_state.value as? UpdateState.Available)?.let { checker.dismiss(it.release.version) }
        _visible.value = false
    }

    fun hide() { _visible.value = false }

    fun download() {
        val r = when (val s = _state.value) {
            is UpdateState.Available -> s.release
            is UpdateState.Error -> s.release ?: return
            else -> return
        }
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Downloading(r, 0f)
            checker.download(r) { p -> _state.value = UpdateState.Downloading(r, p) }
                .onSuccess { apk ->
                    when (val v = ApkVerifier.verify(app, apk)) {
                        ApkVerifier.Verdict.Ok -> _state.value = UpdateState.ReadyToInstall(r, apk)
                        is ApkVerifier.Verdict.Rejected -> { apk.delete(); _state.value = UpdateState.Error(v.reason, r) }
                    }
                }
                .onFailure { _state.value = UpdateState.Error(it.message ?: "La descarga falló", r) }
        }
    }

    fun canInstall() = checker.canInstall()
    fun installIntent(apk: File) = checker.installIntent(apk)
    fun installPermissionIntent() = checker.installPermissionIntent()
}
