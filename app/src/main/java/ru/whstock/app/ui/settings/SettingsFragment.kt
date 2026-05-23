package ru.whstock.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.slidingpanelayout.widget.SlidingPaneLayout
import kotlinx.coroutines.launch
import ru.whstock.app.R
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.databinding.FragmentSettingsBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.ui.appContainer

/**
 * Хост экрана настроек — адаптивный мастер-деталь на [SlidingPaneLayout].
 * Слева список категорий + статус-карточка, справа — дочерний фрагмент выбранной категории.
 * Класс намеренно сохраняет имя `SettingsFragment`: MainActivity опознаёт экран настроек
 * по `fragment is SettingsFragment`, поведение точки входа не меняется.
 */
class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val viewModel by viewModels<SettingsViewModel> { SettingsViewModel.factory(appContainer) }
    private lateinit var categoryAdapter: SettingsCategoryAdapter
    private var selectedCategory: SettingsCategory = SettingsCategory.CONNECTION

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        selectedCategory = SettingsCategory.fromName(savedInstanceState?.getString(STATE_CATEGORY))
        applySafeTopInset(view)

        binding.settingsBackButton.setSafeOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        categoryAdapter = SettingsCategoryAdapter { category -> selectCategory(category, openPane = true) }
        binding.settingsCategoryList.layoutManager = LinearLayoutManager(requireContext())
        binding.settingsCategoryList.adapter = categoryAdapter
        categoryAdapter.setSelected(selectedCategory)

        setupBackPressed()

        // Деталь-фрагмент добавляем только при первом создании — иначе FragmentManager
        // восстановит последний сам после поворота экрана.
        if (savedInstanceState == null) {
            showDetail(selectedCategory)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { renderStatus(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.message.collect { message ->
                message?.let {
                    Toast.makeText(requireContext(), it, Toast.LENGTH_LONG).show()
                    viewModel.consumeMessage()
                }
            }
        }

        viewModel.refreshStats(showMessage = false)
    }

    private fun selectCategory(category: SettingsCategory, openPane: Boolean) {
        selectedCategory = category
        categoryAdapter.setSelected(category)
        showDetail(category)
        if (openPane) binding.settingsPane.openPane()
    }

    private fun showDetail(category: SettingsCategory) {
        childFragmentManager.commit {
            replace(R.id.settings_detail_container, category.createFragment(), category.name)
        }
    }

    private fun setupBackPressed() {
        val pane = binding.settingsPane
        val callback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (pane.isSlideable && pane.isOpen) {
                    pane.closePane()
                }
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, callback)
        pane.addPanelSlideListener(object : SlidingPaneLayout.PanelSlideListener {
            override fun onPanelSlide(panel: View, slideOffset: Float) = Unit
            override fun onPanelOpened(panel: View) {
                callback.isEnabled = pane.isSlideable
            }
            override fun onPanelClosed(panel: View) {
                callback.isEnabled = false
            }
        })
        // Начальное состояние коллбэка после первой раскладки.
        pane.post { callback.isEnabled = pane.isSlideable && pane.isOpen }
    }

    private fun applySafeTopInset(view: View) {
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom
        val comfortGap = resources.getDimensionPixelSize(R.dimen.space_8)
        ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
            val statusTop = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            target.setPadding(initialLeft, initialTop + statusTop + comfortGap, initialRight, initialBottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    private fun renderStatus(settings: AppSettings) {
        val (color, title) = when {
            settings.developerOfflineMode -> R.color.warning to "Оффлайн демо-режим"
            settings.serverUrl.isBlank() -> R.color.danger to "Сервер не указан"
            else -> R.color.success to "Сервер настроен"
        }
        binding.settingsStatus.statusDot.backgroundTintList =
            ContextCompat.getColorStateList(requireContext(), color)
        binding.settingsStatus.statusTitle.text = title

        val parts = buildList {
            add(if (settings.oneCOrganization.isNotBlank()) "организация ✓" else "организация —")
            add(if (settings.rubPerAccountingUnit > 0.0) "курс у.е. ✓" else "курс у.е. —")
            add("складов: ${settings.warehouses.size}")
        }
        binding.settingsStatus.statusSubtitle.text = parts.joinToString(" • ")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CATEGORY, selectedCategory.name)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val STATE_CATEGORY = "settings_selected_category"
    }
}
