package ru.whstock.app.ui

import androidx.fragment.app.Fragment
import ru.whstock.app.WarehouseApplication

val Fragment.appContainer get() = (requireActivity().application as WarehouseApplication).appContainer
