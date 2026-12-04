package com.cse489.smartlandmarks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Keeps a foreground mutation alive through rotation; does not retain a View or Activity. */
class ScreenOperations : ViewModel() {
    sealed class State {
        object Idle : State()
        object Busy : State()
        class Finished(val success: Boolean, val message: String, val clearForm: Boolean) : State()
    }
    private val mutable = MutableStateFlow<State>(State.Idle)
    val state = mutable.asStateFlow()
    val busy: Boolean get() = mutable.value !is State.Idle
    fun start(success: String, clearForm: Boolean, action: suspend () -> Unit) {
        if (busy) return
        mutable.value=State.Busy
        viewModelScope.launch {
            try { action(); mutable.value=State.Finished(true,success,clearForm) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val text = when(e) {
                    is PhotoProblem -> e.message ?: "Choose a valid photo."
                    is ApiFailure -> if (e.code in listOf(400,403,404)) friendlyError(e) else "Could not confirm the change. Refresh before trying again."
                    else -> "Could not confirm the change. Refresh before trying again."
                }
                mutable.value=State.Finished(false,text,false)
            }
        }
    }
    fun consume(result: State.Finished) { if (mutable.value === result) mutable.value=State.Idle }
}
