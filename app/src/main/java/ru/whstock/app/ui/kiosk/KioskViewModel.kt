package ru.whstock.app.ui.kiosk

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.Product

class KioskViewModel(private val container: AppContainer) : ViewModel() {
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _product = MutableStateFlow<Product?>(null)
    val product: StateFlow<Product?> = _product.asStateFlow()

    fun search(code: String, explicitType: String? = null) {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            val result = container.productRepository.searchProductByCode(code, explicitType)
            _loading.value = false
            result
                .onSuccess { _product.value = it }
                .onFailure { _error.value = it.message ?: "Ошибка поиска" }
        }
    }

    fun clearProduct() {
        _product.value = null
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return KioskViewModel(container) as T
                }
            }
    }
}
