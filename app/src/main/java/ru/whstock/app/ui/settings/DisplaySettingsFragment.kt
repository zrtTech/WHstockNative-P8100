package ru.whstock.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.databinding.FragmentSettingsDisplayBinding
import ru.whstock.app.domain.model.AppSettings

/** Категория «Отображение карточки»: какие поля видны менеджеру. */
class DisplaySettingsFragment : BaseSettingsCategoryFragment() {
    private var _binding: FragmentSettingsDisplayBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsDisplayBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.saveButton.setSafeOnClickListener { save() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bind(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.busyAction.collect { action ->
                val busy = action == SettingsBusyAction.SAVE
                (binding.saveButton as MaterialButton).isEnabled = !busy
                binding.saveButton.text = if (busy) "Сохранение..." else "Сохранить"
            }
        }
    }

    private fun bind(settings: AppSettings) = with(binding) {
        showWidthCheck.isChecked = settings.showWidth
        showDensityCheck.isChecked = settings.showDensity
        showBrandCheck.isChecked = settings.showBrand
        showCompositionCheck.isChecked = settings.showComposition
        showFullNameCheck.isChecked = settings.showFullName
        allowNewBrandsCheck.isChecked = settings.allowNewBrands
        contextKeyboardCheck.isChecked = settings.useContextKeyboard
    }

    private fun save() {
        val updated = viewModel.settings.value.copy(
            showWidth = binding.showWidthCheck.isChecked,
            showDensity = binding.showDensityCheck.isChecked,
            showBrand = binding.showBrandCheck.isChecked,
            showComposition = binding.showCompositionCheck.isChecked,
            showFullName = binding.showFullNameCheck.isChecked,
            allowNewBrands = binding.allowNewBrandsCheck.isChecked,
            useContextKeyboard = binding.contextKeyboardCheck.isChecked
        )
        viewModel.save(updated)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
