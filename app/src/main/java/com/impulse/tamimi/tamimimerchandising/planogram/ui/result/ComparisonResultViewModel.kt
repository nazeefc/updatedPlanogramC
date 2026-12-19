package com.impulse.tamimi.tamimimerchandising.planogram.ui.result

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.impulse.tamimi.tamimimerchandising.planogram.data.ComplianceEngine
import com.impulse.tamimi.tamimimerchandising.planogram.data.ComplianceResult
import com.impulse.tamimi.tamimimerchandising.planogram.data.DisplayEntity
import com.impulse.tamimi.tamimimerchandising.planogram.data.PlanogramRepository
import com.impulse.tamimi.tamimimerchandising.planogram.data.RealComplianceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ComparisonUiState(
    val running: Boolean = true,
    val display: DisplayEntity? = null,
    val result: ComplianceResult? = null,
    val error: String? = null
)

class ComparisonResultViewModel(
    app: Application,
    savedStateHandle: SavedStateHandle
) : AndroidViewModel(app) {

    private val repository = PlanogramRepository.get(app)
    private val displayId: String = checkNotNull(savedStateHandle["displayId"])
    private val engine: ComplianceEngine = RealComplianceEngine(app)

    private val _uiState = MutableStateFlow(ComparisonUiState())
    val uiState: StateFlow<ComparisonUiState> = _uiState.asStateFlow()

    init {
        compare()
    }

    fun compare() {
        _uiState.update { it.copy(running = true, error = null) }
        viewModelScope.launch {
            try {
                val display = repository.display(displayId).first()
                val skus = repository.skus(displayId).first()
                if (display == null) {
                    _uiState.value = ComparisonUiState(
                        running = false,
                        error = "Display $displayId is not in the database."
                    )
                    return@launch
                }
                // The engine downloads images and runs OpenCV / ML Kit; it switches to its own
                // dispatcher internally, so this only keeps it off the main thread.
                val result = withContext(Dispatchers.Default) { engine.compare(display, skus) }
                _uiState.value = ComparisonUiState(
                    running = false,
                    display = display,
                    result = result
                )
            } catch (e: Exception) {
                _uiState.value = ComparisonUiState(
                    running = false,
                    error = e.message ?: "Comparison failed."
                )
            }
        }
    }
}
