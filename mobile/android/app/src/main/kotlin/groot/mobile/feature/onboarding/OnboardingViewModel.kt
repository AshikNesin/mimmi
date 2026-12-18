package groot.mobile.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import groot.mobile.data.ConnectResult
import groot.mobile.data.DiaryRepository
import groot.mobile.data.UnlockResult
import groot.mobile.data.crypto.RecoveryKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class OnboardingError { Unreachable, BadToken, NotMimmi, CreateFailed, Typo, WrongKey, InvalidKey }

sealed interface OnboardingStep {
    data object Connect : OnboardingStep
    /** A fresh server: show the new key once and wait for the user to confirm they saved it (P2). */
    class NewKey(val masterKey: ByteArray, val recoveryKey: String) : OnboardingStep
    class Unlock(val keycheck: ByteArray) : OnboardingStep
    data object Done : OnboardingStep
}

data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.Connect,
    val url: String = "",
    val token: String = "",
    val key: String = "",
    val saved: Boolean = false,
    val busy: Boolean = false,
    val error: OnboardingError? = null,
)

class OnboardingViewModel(private val repo: DiaryRepository) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingState(url = repo.prefs.current.serverUrl.removePrefix("https://")))
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    fun setUrl(v: String) = _state.update { it.copy(url = v, error = null) }
    fun setToken(v: String) = _state.update { it.copy(token = v, error = null) }
    fun setKey(v: String) = _state.update { it.copy(key = v, error = null) }
    fun setSaved(v: Boolean) = _state.update { it.copy(saved = v) }
    fun back() = _state.update { it.copy(step = OnboardingStep.Connect, error = null, key = "", saved = false) }

    fun connect() {
        val s = _state.value
        if (s.url.isBlank() || s.token.isBlank() || s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val next = when (val r = repo.connect(s.url, s.token)) {
                ConnectResult.Fresh -> {
                    val mk = repo.vault.create()
                    _state.value.copy(step = OnboardingStep.NewKey(mk, RecoveryKey.encode(mk)))
                }
                is ConnectResult.Existing -> _state.value.copy(step = OnboardingStep.Unlock(r.keycheck))
                is ConnectResult.Failed -> _state.value.copy(
                    error = when (r.reason) {
                        ConnectResult.Reason.Unreachable -> OnboardingError.Unreachable
                        ConnectResult.Reason.BadToken -> OnboardingError.BadToken
                        ConnectResult.Reason.NotMimmi -> OnboardingError.NotMimmi
                    },
                )
            }
            _state.value = next.copy(busy = false)
        }
    }

    fun confirmNewKey() {
        val step = _state.value.step as? OnboardingStep.NewKey ?: return
        if (!_state.value.saved || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val ok = repo.createDiary(step.masterKey)
            _state.update { it.copy(busy = false, step = if (ok) OnboardingStep.Done else it.step, error = if (ok) null else OnboardingError.CreateFailed) }
        }
    }

    fun unlock() {
        val step = _state.value.step as? OnboardingStep.Unlock ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val r = repo.unlock(_state.value.key, step.keycheck)
            _state.update {
                when (r) {
                    UnlockResult.Ok -> it.copy(busy = false, step = OnboardingStep.Done)
                    UnlockResult.Typo -> it.copy(busy = false, error = OnboardingError.Typo)
                    UnlockResult.WrongKey -> it.copy(busy = false, error = OnboardingError.WrongKey)
                    UnlockResult.Invalid -> it.copy(busy = false, error = OnboardingError.InvalidKey)
                }
            }
        }
    }
}
