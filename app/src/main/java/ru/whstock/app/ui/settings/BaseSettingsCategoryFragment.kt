package ru.whstock.app.ui.settings

import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import ru.whstock.app.ui.appContainer

/**
 * База для дочерних фрагментов категорий настроек. Делит один [SettingsViewModel] с хостом
 * (`SettingsFragment`) через scope родительского фрагмента — поэтому состояние/действия общие,
 * а сообщения (toast) собираются единожды в хосте.
 *
 * Каждый дочерний фрагмент читает срез из `viewModel.settings.value` и сохраняет его через
 * `viewModel.save(viewModel.settings.value.copy(...))` — `copy` сохраняет все прочие поля.
 */
abstract class BaseSettingsCategoryFragment : Fragment() {

    protected val viewModel by viewModels<SettingsViewModel>(
        ownerProducer = { requireParentFragment() }
    ) { SettingsViewModel.factory(appContainer) }

    /**
     * Раскрывающийся блок «Дополнительно»: клик по [header] переключает видимость [content]
     * с плавной анимацией и поворотом [chevron].
     */
    protected fun setupExpander(header: View, content: View, chevron: View) {
        chevron.rotation = if (content.visibility == View.VISIBLE) 180f else 0f
        header.setOnClickListener {
            val show = content.visibility != View.VISIBLE
            (view as? ViewGroup)?.let { TransitionManager.beginDelayedTransition(it) }
            content.visibility = if (show) View.VISIBLE else View.GONE
            chevron.animate().rotation(if (show) 180f else 0f).setDuration(150).start()
        }
    }

    protected fun EditText.setTextIfChanged(value: String) {
        if (text?.toString() != value) setText(value)
    }
}
