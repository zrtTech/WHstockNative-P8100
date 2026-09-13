package ru.whstock.app.ui.keyboard

import android.view.View
import androidx.fragment.app.Fragment

interface ContextKeyboardHost {
    fun bindContextKeyboard(root: View?)
}

fun Fragment.bindContextKeyboard(root: View?) {
    (activity as? ContextKeyboardHost)?.bindContextKeyboard(root)
}
