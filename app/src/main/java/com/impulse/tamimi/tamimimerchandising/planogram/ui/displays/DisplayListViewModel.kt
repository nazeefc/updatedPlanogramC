package com.impulse.tamimi.tamimimerchandising.planogram.ui.displays

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.impulse.tamimi.tamimimerchandising.planogram.data.DisplayEntity
import com.impulse.tamimi.tamimimerchandising.planogram.data.PlanogramRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DisplayListUiState(
    val displays: List<DisplayEntity> = emptyList(),
    val loading: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayListViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = PlanogramRepository.get(app)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _seeded = MutableStateFlow(false)

    val uiState: StateFlow<DisplayListUiState> =
        _seeded
            .flatMapLatest { ready ->
                if (!ready) MutableStateFlow(DisplayListUiState(loading = true))
                else _query.flatMapLatest { q ->
                    repository.displays(q).map { DisplayListUiState(it, loading = false) }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DisplayListUiState())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            repository.ensureSeeded()
            _seeded.value = true
        }
    }

    fun onQueryChange(value: String) {
        _query.value = value
    }
}
