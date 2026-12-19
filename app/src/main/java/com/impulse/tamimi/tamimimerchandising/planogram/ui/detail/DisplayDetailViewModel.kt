package com.impulse.tamimi.tamimimerchandising.planogram.ui.detail

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.impulse.tamimi.tamimimerchandising.planogram.data.DisplayEntity
import com.impulse.tamimi.tamimimerchandising.planogram.data.DisplaySkuEntity
import com.impulse.tamimi.tamimimerchandising.planogram.data.PlanogramRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DisplayDetailUiState(
    val display: DisplayEntity? = null,
    val skus: List<DisplaySkuEntity> = emptyList()
)

class DisplayDetailViewModel(
    app: Application,
    savedStateHandle: SavedStateHandle
) : AndroidViewModel(app) {

    private val repository = PlanogramRepository.get(app)
    private val displayId: String = checkNotNull(savedStateHandle["displayId"])

    val uiState: StateFlow<DisplayDetailUiState> =
        combine(repository.display(displayId), repository.skus(displayId)) { display, skus ->
            DisplayDetailUiState(display, skus)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            DisplayDetailUiState()
        )
}
