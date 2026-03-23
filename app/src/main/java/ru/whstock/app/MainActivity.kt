package ru.whstock.app

import android.os.Bundle
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.widget.EditText
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.google.android.material.badge.BadgeDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.core.scanner.ScannerInputBuffer
import ru.whstock.app.databinding.ActivityMainBinding
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.documents.DocumentEditorFragment
import ru.whstock.app.ui.documents.DocumentListFragment
import ru.whstock.app.ui.kiosk.KioskFragment
import ru.whstock.app.ui.product.ProductCardFragment
import ru.whstock.app.ui.settings.SettingsFragment

class MainActivity : AppCompatActivity(), ScannerInputBuffer.Listener {
    private lateinit var binding: ActivityMainBinding
    private val container by lazy { (application as WarehouseApplication).appContainer }
    private val viewModel by viewModels<MainViewModel> { MainViewModel.factory(container) }
    private lateinit var scannerInputBuffer: ScannerInputBuffer
    private var suppressNavCallback = false

    // Одно из двух будет null в зависимости от конфигурации экрана
    private val bottomNav get() = binding.bottomNavigation
    private val navRail get() = binding.navigationRail

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Toolbar присутствует только в phone/portrait layout
        binding.toolbar?.let { toolbar ->
            setSupportActionBar(toolbar)
            toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }

        supportFragmentManager.addOnBackStackChangedListener { syncChromeWithCurrentFragment() }

        scannerInputBuffer = ScannerInputBuffer(this)

        setupNavigation()
        setupRailFooterButtons()

        lifecycleScope.launch {
            viewModel.managerLoggedIn.collect { loggedIn ->
                setNavVisible(
                    loggedIn && supportFragmentManager.findFragmentById(R.id.fragment_container) !is ProductCardFragment
                )
                invalidateOptionsMenu()
                if (!loggedIn && supportFragmentManager.findFragmentById(R.id.fragment_container) !is KioskFragment) {
                    openKiosk()
                } else if (loggedIn && supportFragmentManager.findFragmentById(R.id.fragment_container) is KioskFragment) {
                    openDocumentList(viewModel.selectedType.value)
                }
                syncChromeWithCurrentFragment()
            }
        }

        lifecycleScope.launch {
            while (true) {
                viewModel.refreshManagerState()
                delay(30_000)
            }
        }

        // Badge-счётчики на вкладках
        observeNavBadge(R.id.nav_receive, viewModel.badgeReceive)
        observeNavBadge(R.id.nav_move, viewModel.badgeMove)
        observeNavBadge(R.id.nav_writeoff, viewModel.badgeWriteoff)
        observeNavBadge(R.id.nav_stockin, viewModel.badgeStockin)
        observeNavBadge(R.id.nav_price, viewModel.badgePrice)

        if (savedInstanceState == null) {
            lifecycleScope.launch {
                if (container.settingsRepository.isLoggedIn()) {
                    openDocumentList(DocumentType.RECEIVE)
                } else {
                    openKiosk()
                }
            }
        }
    }

    private fun setupNavigation() {
        val listener = NavigationBarView.OnItemSelectedListener { item ->
            if (suppressNavCallback) return@OnItemSelectedListener true
            when (item.itemId) {
                R.id.nav_receive -> openDocumentList(DocumentType.RECEIVE, syncNav = false)
                R.id.nav_move -> openDocumentList(DocumentType.MOVE, syncNav = false)
                R.id.nav_writeoff -> openDocumentList(DocumentType.WRITEOFF, syncNav = false)
                R.id.nav_stockin -> openDocumentList(DocumentType.STOCKIN, syncNav = false)
                R.id.nav_price -> openDocumentList(DocumentType.PRICE, syncNav = false)
            }
            true
        }
        bottomNav?.setOnItemSelectedListener(listener)
        navRail?.setOnItemSelectedListener(listener)
    }

    private fun setupRailFooterButtons() {
        binding.navRailSettingsButton?.setOnClickListener {
            if (viewModel.managerLoggedIn.value) openSettings()
        }
        binding.navRailLogoutButton?.setOnClickListener {
            viewModel.logout()
        }
    }

    private fun setNavVisible(visible: Boolean) {
        bottomNav?.isVisible = visible
        // На Rail-макете прячем всю левую колонку (Rail + кнопки футера)
        binding.navRailColumn?.isVisible = visible
    }

    private fun setNavSelectedItem(itemId: Int) {
        suppressNavCallback = true
        bottomNav?.selectedItemId = itemId
        navRail?.selectedItemId = itemId
        suppressNavCallback = false
    }

    private fun setTitle(title: String) {
        binding.toolbar?.title = title
        // Navigation Rail не имеет title — заголовок отображается в шапке Rail
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // Overflow menu только при наличии toolbar (phone/portrait)
        if (binding.toolbar != null) {
            menuInflater.inflate(R.menu.menu_main, menu)
        }
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val managerVisible = viewModel.managerLoggedIn.value
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val showOverflow = managerVisible &&
            fragment !is DocumentEditorFragment &&
            fragment !is SettingsFragment &&
            fragment !is ProductCardFragment
        menu.findItem(R.id.action_logout)?.isVisible = showOverflow
        menu.findItem(R.id.action_settings)?.isVisible = showOverflow
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_logout -> {
                viewModel.logout()
                true
            }
            R.id.action_settings -> {
                openSettings()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val currentFocus = currentFocus
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val textEditorFocused = currentFocus is EditText || currentFocus?.onCheckIsTextEditor() == true
        val fromSoftKeyboard = event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD
        val formScreen = fragment is DocumentEditorFragment || fragment is SettingsFragment
        val canCapture = !formScreen && !textEditorFocused && !fromSoftKeyboard
        if (canCapture && scannerInputBuffer.onKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onScanDetected(code: String) {
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (fragment is ScanConsumer) {
            fragment.onScan(code)
        }
    }

    fun openKiosk() {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, KioskFragment())
        }
        setNavVisible(false)
        setTitle(getString(R.string.kiosk_title))
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
        invalidateOptionsMenu()
    }

    fun openProductCard() {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, ProductCardFragment())
            addToBackStack(ProductCardFragment::class.java.simpleName)
        }
        setNavVisible(false)
        setTitle("Карточка товара")
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        invalidateOptionsMenu()
    }

    fun openDocumentList(type: DocumentType, syncNav: Boolean = true) {
        viewModel.setSelectedType(type)
        val targetItemId = when (type) {
            DocumentType.RECEIVE -> R.id.nav_receive
            DocumentType.MOVE -> R.id.nav_move
            DocumentType.WRITEOFF -> R.id.nav_writeoff
            DocumentType.STOCKIN -> R.id.nav_stockin
            DocumentType.PRICE -> R.id.nav_price
        }
        val currentBottomSelected = bottomNav?.selectedItemId
        val currentRailSelected = navRail?.selectedItemId
        if (syncNav && currentBottomSelected != targetItemId && currentRailSelected != targetItemId) {
            setNavSelectedItem(targetItemId)
        }
        supportFragmentManager.commit {
            replace(R.id.fragment_container, DocumentListFragment.newInstance(type.name))
        }
        setNavVisible(true)
        setTitle(type.title)
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
        invalidateOptionsMenu()
    }

    fun openDocumentEditor(documentId: String) {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, DocumentEditorFragment.newInstance(documentId))
            addToBackStack(DocumentEditorFragment::class.java.simpleName)
        }
        setNavVisible(false)
        setTitle("Документ")
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        invalidateOptionsMenu()
    }

    fun openSettings() {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, SettingsFragment())
            addToBackStack(SettingsFragment::class.java.simpleName)
        }
        setNavVisible(false)
        setTitle(getString(R.string.settings))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        invalidateOptionsMenu()
    }

    private fun syncChromeWithCurrentFragment() {
        when (supportFragmentManager.findFragmentById(R.id.fragment_container)) {
            is KioskFragment -> {
                setNavVisible(false)
                setTitle(getString(R.string.kiosk_title))
                supportActionBar?.setDisplayHomeAsUpEnabled(false)
            }
            is DocumentListFragment -> {
                setNavVisible(viewModel.managerLoggedIn.value)
                setTitle(viewModel.selectedType.value.title)
                supportActionBar?.setDisplayHomeAsUpEnabled(false)
            }
            is DocumentEditorFragment -> {
                setNavVisible(false)
                setTitle("Документ")
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
            is SettingsFragment -> {
                setNavVisible(false)
                setTitle(getString(R.string.settings))
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
            is ProductCardFragment -> {
                setNavVisible(false)
                setTitle("Карточка товара")
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
        }
        invalidateOptionsMenu()
    }

    private fun observeNavBadge(itemId: Int, flow: StateFlow<Int>) {
        lifecycleScope.launch {
            flow.collect { count ->
                if (count > 0) {
                    bottomNav?.getOrCreateBadge(itemId)?.apply {
                        isVisible = true
                        number = count
                    }
                    navRail?.getOrCreateBadge(itemId)?.apply {
                        isVisible = true
                        number = count
                    }
                } else {
                    bottomNav?.removeBadge(itemId)
                    navRail?.removeBadge(itemId)
                }
            }
        }
    }

    fun showLoginDialog(customerMode: Boolean = false) {
        val input = EditText(this).apply {
            hint = "Пароль"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (customerMode) "Временный менеджерский доступ" else "Вход персонала")
            .setView(input)
            .setPositiveButton("Войти") { _, _ ->
                lifecycleScope.launch {
                    val ok = container.settingsRepository.verifyManagerPassword(input.text.toString())
                    if (ok) {
                        if (customerMode) {
                            viewModel.enableTemporaryManagerMode(true)
                            invalidateOptionsMenu()
                        } else {
                            viewModel.loginSuccess()
                        }
                        if (!customerMode && supportFragmentManager.findFragmentById(R.id.fragment_container) is KioskFragment) {
                            openDocumentList(DocumentType.RECEIVE)
                        }
                    } else {
                        Toast.makeText(this@MainActivity, "Неверный пароль", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
