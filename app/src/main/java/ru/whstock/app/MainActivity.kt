package ru.whstock.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.badge.BadgeDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ru.whstock.app.core.scanner.UsbSerialScanManager
import ru.whstock.app.core.common.SoundManager
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.core.scanner.ScannerInputBuffer
import ru.whstock.app.databinding.ActivityMainBinding
import ru.whstock.app.databinding.DialogLoginBinding
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.stripLeadingDocumentTypeTitle
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.documents.DocumentEditorFragment
import ru.whstock.app.ui.documents.DocumentListFragment
import ru.whstock.app.ui.kiosk.KioskFragment
import ru.whstock.app.ui.keyboard.ContextKeyboardController
import ru.whstock.app.ui.keyboard.ContextKeyboardHost
import ru.whstock.app.ui.product.ProductCardFragment
import ru.whstock.app.ui.settings.SettingsFragment

class MainActivity : AppCompatActivity(), ScannerInputBuffer.Listener, ContextKeyboardHost {
    private lateinit var binding: ActivityMainBinding
    private val container by lazy { (application as WarehouseApplication).appContainer }
    private val viewModel by viewModels<MainViewModel> { MainViewModel.factory(container) }
    private lateinit var scannerInputBuffer: ScannerInputBuffer
    private lateinit var contextKeyboard: ContextKeyboardController
    private var suppressNavCallback = false
    private var managerLoginDialog: androidx.appcompat.app.AlertDialog? = null
    private var employeeLoginDialog: androidx.appcompat.app.AlertDialog? = null
    private var kioskRedirectJob: Job? = null
    private var previousManagerLoggedIn: Boolean? = null
    private var usbSerialScanManager: UsbSerialScanManager? = null
    private var usbSerialConfigKey: Pair<Boolean, Int>? = null
    private var urovoScanReceiverRegistered = false
    private val urovoScanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val code = intent?.getStringExtra(UROVO_BARCODE_EXTRA)?.trim().orEmpty()
            if (code.isNotEmpty()) {
                scannerInputBuffer.submitRaw(code)
            }
        }
    }

    // Одно из двух будет null в зависимости от конфигурации экрана
    private val bottomNav get() = binding.bottomNavigation
    private val navRail get() = binding.navigationRail

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        contextKeyboard = ContextKeyboardController(this) {
            supportFragmentManager.findFragmentById(R.id.fragment_container) is KioskFragment
        }

        // Toolbar присутствует только в phone/portrait layout
        binding.toolbar?.let { toolbar ->
            setSupportActionBar(toolbar)
            toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }

        supportFragmentManager.addOnBackStackChangedListener { syncChromeWithCurrentFragment() }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (contextKeyboard.dismissOnBack()) return
                    val f = supportFragmentManager.findFragmentById(R.id.fragment_container)
                    container.logAppFlow("back_pressed fragment=${f?.javaClass?.simpleName ?: "none"}")
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        )

        scannerInputBuffer = ScannerInputBuffer(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.settingsRepository.settingsFlow.collect { s ->
                    scannerInputBuffer.setTimeoutMs(s.scanBufferTimeoutMs.coerceIn(50L, 10_000L))
                    scannerInputBuffer.setMinLength(s.scanMinCodeLength.coerceIn(1, 128))
                    scannerInputBuffer.setTreatNumpadEnter(s.scanTreatNumpadEnter)
                    scannerInputBuffer.setTreatCrChar(s.scanTreatCrChar)
                    scannerInputBuffer.setTreatEscapeSuffix(s.scanTreatEscapeSuffix)
                    contextKeyboard.enabled = s.useContextKeyboard

                    val serialKey = s.scanSerialEnabled to s.scanSerialBaudRate.coerceIn(300, 921_600)
                    if (serialKey != usbSerialConfigKey) {
                        usbSerialScanManager?.stop()
                        usbSerialScanManager = null
                        usbSerialConfigKey = serialKey
                        if (s.scanSerialEnabled) {
                            val baud = serialKey.second
                            val mgr = UsbSerialScanManager(applicationContext, baud) { line ->
                                scannerInputBuffer.submitRaw(line)
                            }
                            usbSerialScanManager = mgr
                            mgr.start(lifecycleScope)
                        }
                    }
                }
            }
        }

        setupNavigation()
        setupCustomRailNavigation()
        setupRailFooterButtons()

        lifecycleScope.launch {
            viewModel.managerLoggedIn.collect { loggedIn ->
                if (previousManagerLoggedIn == true && !loggedIn) {
                    val f = supportFragmentManager.findFragmentById(R.id.fragment_container)
                    container.logAppFlow(
                        "session_expired fragment=${f?.javaClass?.simpleName ?: "none"}"
                    )
                }
                previousManagerLoggedIn = loggedIn

                kioskRedirectJob?.cancel()
                setNavVisible(
                    loggedIn && supportFragmentManager.findFragmentById(R.id.fragment_container) !is ProductCardFragment
                )
                invalidateOptionsMenu()
                if (!loggedIn && shouldRedirectToKiosk()) {
                    // Avoid accidental jump to kiosk on transient auth-state reads.
                    // Re-check once after a short delay before actual redirect.
                    // BUGFIX: manager/document/settings screens are excluded from redirect —
                    // a cashier should not lose an in-progress document just because the
                    // session timer fired while they were filling in a form.
                    kioskRedirectJob = lifecycleScope.launch {
                        delay(1500)
                        viewModel.refreshManagerState()
                        if (!viewModel.managerLoggedIn.value && shouldRedirectToKiosk()) {
                            val f = supportFragmentManager.findFragmentById(R.id.fragment_container)
                            container.logAppFlow(
                                "forced_kiosk_redirect reason=manager_session_after_delay fragment=${f?.javaClass?.simpleName ?: "none"}"
                            )
                            openKiosk("manager_session_after_delay")
                        }
                    }
                } else if (loggedIn && supportFragmentManager.findFragmentById(R.id.fragment_container) is KioskFragment) {
                    openDocumentList(viewModel.selectedType.value)
                }
                syncChromeWithCurrentFragment()
            }
        }

        lifecycleScope.launch {
            while (true) {
                viewModel.refreshManagerState()
                viewModel.refreshEmployeeState()
                delay(30_000)
            }
        }

        // Outbox count — обновляет меню при изменении очереди
        lifecycleScope.launch {
            viewModel.outboxCount.collect { invalidateOptionsMenu() }
        }

        // Attention count — отдельный пункт меню «Требуют внимания»
        lifecycleScope.launch {
            viewModel.attentionCount.collect { invalidateOptionsMenu() }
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
                    openKiosk("cold_start_not_logged_in")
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

    private data class CustomNavItem(
        val itemId: Int,
        val type: DocumentType,
        val root: View,
        val icon: ImageView?,
        val label: TextView?,
        val badge: TextView?
    )

    private fun setupCustomRailNavigation() {
        customNavItems().forEach { item ->
            item.root.setOnClickListener {
                if (!suppressNavCallback) {
                    openDocumentList(item.type, syncNav = false)
                }
            }
        }
    }

    private fun customNavItems(): List<CustomNavItem> = listOfNotNull(
        customNavItem(
            itemId = R.id.nav_receive,
            rootId = R.id.custom_nav_receive,
            type = DocumentType.RECEIVE,
            iconId = R.id.nav_receive_icon,
            labelId = R.id.nav_receive_label,
            badgeId = R.id.nav_receive_badge
        ),
        customNavItem(
            itemId = R.id.nav_move,
            rootId = R.id.custom_nav_move,
            type = DocumentType.MOVE,
            iconId = R.id.nav_move_icon,
            labelId = R.id.nav_move_label,
            badgeId = R.id.nav_move_badge
        ),
        customNavItem(
            itemId = R.id.nav_writeoff,
            rootId = R.id.custom_nav_writeoff,
            type = DocumentType.WRITEOFF,
            iconId = R.id.nav_writeoff_icon,
            labelId = R.id.nav_writeoff_label,
            badgeId = R.id.nav_writeoff_badge
        ),
        customNavItem(
            itemId = R.id.nav_stockin,
            rootId = R.id.custom_nav_stockin,
            type = DocumentType.STOCKIN,
            iconId = R.id.nav_stockin_icon,
            labelId = R.id.nav_stockin_label,
            badgeId = R.id.nav_stockin_badge
        ),
        customNavItem(
            itemId = R.id.nav_price,
            rootId = R.id.custom_nav_price,
            type = DocumentType.PRICE,
            iconId = R.id.nav_price_icon,
            labelId = R.id.nav_price_label,
            badgeId = R.id.nav_price_badge
        )
    )

    private fun customNavItem(
        itemId: Int,
        rootId: Int,
        type: DocumentType,
        iconId: Int,
        labelId: Int,
        badgeId: Int
    ): CustomNavItem? {
        val root = findViewById<View>(rootId) ?: return null
        return CustomNavItem(
            itemId = itemId,
            type = type,
            root = root,
            icon = findViewById(iconId),
            label = findViewById(labelId),
            badge = findViewById(badgeId)
        )
    }

    private fun setupRailFooterButtons() {
        findViewById<View?>(R.id.nav_rail_settings_button)?.setOnClickListener {
            openSettings()
        }
        findViewById<View?>(R.id.nav_rail_logout_button)?.setOnClickListener {
            confirmExitWithQueue {
                viewModel.logout()
                openKiosk("explicit_logout")
            }
        }
    }

    /**
     * Защита от тихой потери накопленных правок при выходе/logout.
     * Если очередь правок не пуста — спрашиваем менеджера, что сделать, и НИКОГДА не стираем
     * молча. Если очередь пуста — выполняем выход сразу.
     */
    private fun confirmExitWithQueue(onProceed: () -> Unit) {
        val size = viewModel.pendingQueueSize()
        if (size <= 0) {
            onProceed()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("В очереди $size ${pluralPravok(size)}")
            .setMessage("Накопленные правки ещё не отправлены в 1С. Что сделать перед выходом?")
            .setPositiveButton("Отправить всё в 1С") { _, _ ->
                Toast.makeText(this, "Отправка очереди...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val (sent, errors) = viewModel.flushPendingQueue()
                    val remaining = viewModel.pendingQueueSize()
                    if (errors > 0 || remaining > 0) {
                        Toast.makeText(
                            this@MainActivity,
                            "Отправлено: $sent, ошибок: $errors. Очередь сохранена ($remaining).",
                            Toast.LENGTH_LONG
                        ).show()
                        // Не выходим, чтобы менеджер увидел оставшиеся правки.
                    } else {
                        Toast.makeText(this@MainActivity, "Отправлено: $sent", Toast.LENGTH_LONG).show()
                        onProceed()
                    }
                }
            }
            .setNegativeButton("Выйти, сохранив очередь") { _, _ -> onProceed() }
            .setNeutralButton("Отмена", null)
            .show()
    }

    private fun pluralPravok(n: Int): String {
        val mod10 = n % 10
        val mod100 = n % 100
        return when {
            mod10 == 1 && mod100 != 11 -> "правка"
            mod10 in 2..4 && mod100 !in 12..14 -> "правки"
            else -> "правок"
        }
    }

    private fun setNavVisible(visible: Boolean) {
        bottomNav?.isVisible = visible
        // На Rail-макете прячем всю левую колонку (Rail + кнопки футера)
        binding.navRailColumn?.isVisible = visible
        updatePhoneContainerBottomInset()
    }

    private fun setAppBarVisible(visible: Boolean) {
        binding.appBarLayout?.isVisible = visible
        updatePhoneContainerAppBarBehavior(visible)
        updatePhoneContainerBottomInset()
    }

    private fun updatePhoneContainerAppBarBehavior(appBarVisible: Boolean) {
        val params = binding.fragmentContainer.layoutParams
            as? androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams
            ?: return
        val shouldUseAppBarBehavior = appBarVisible && binding.appBarLayout != null
        params.behavior = if (shouldUseAppBarBehavior) {
            com.google.android.material.appbar.AppBarLayout.ScrollingViewBehavior()
        } else {
            null
        }
        binding.fragmentContainer.layoutParams = params
    }

    private fun updatePhoneContainerBottomInset() {
        val params = binding.fragmentContainer.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val bottomInset = if (bottomNav?.isVisible == true) {
            bottomNav?.height?.takeIf { it > 0 } ?: dp(80)
        } else {
            0
        }
        if (params.bottomMargin != bottomInset) {
            params.bottomMargin = bottomInset
            binding.fragmentContainer.layoutParams = params
        }
    }

    private fun setNavSelectedItem(itemId: Int) {
        suppressNavCallback = true
        bottomNav?.selectedItemId = itemId
        navRail?.selectedItemId = itemId
        setCustomNavSelected(itemId)
        suppressNavCallback = false
    }

    private fun setCustomNavSelected(itemId: Int) {
        customNavItems().forEach { item ->
            val selected = item.itemId == itemId
            val sectionColor = ContextCompat.getColor(this, railSectionColor(item.type))
            val fillColor = if (selected) {
                sectionColor
            } else {
                ContextCompat.getColor(this, R.color.surface_card)
            }
            val strokeColor = if (selected) {
                sectionColor
            } else {
                ContextCompat.getColor(this, R.color.divider)
            }
            val contentColor = ContextCompat.getColor(
                this,
                if (selected) R.color.on_primary else R.color.text_primary
            )
            item.root.isSelected = selected
            item.root.background = navItemBackground(fillColor, strokeColor, if (selected) 0 else 1)
            item.icon?.setColorFilter(contentColor)
            item.label?.setTextColor(contentColor)
            item.label?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun updateCustomNavBadge(itemId: Int, count: Int) {
        val badge = when (itemId) {
            R.id.nav_receive -> findViewById<TextView>(R.id.nav_receive_badge)
            R.id.nav_move -> findViewById<TextView>(R.id.nav_move_badge)
            R.id.nav_writeoff -> findViewById<TextView>(R.id.nav_writeoff_badge)
            R.id.nav_stockin -> findViewById<TextView>(R.id.nav_stockin_badge)
            R.id.nav_price -> findViewById<TextView>(R.id.nav_price_badge)
            else -> null
        }
        badge?.isVisible = count > 0
        badge?.text = if (count > 99) "99+" else count.toString()
    }

    private fun navItemBackground(fillColor: Int, strokeColor: Int, strokeWidthDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(fillColor)
            if (strokeWidthDp > 0) {
                setStroke(dp(strokeWidthDp), strokeColor)
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setTitle(title: String) {
        binding.toolbar?.title = title
        // Navigation Rail не имеет title — заголовок отображается в шапке Rail
    }

    private fun updateRailHeader(type: DocumentType?) {
        val rail = navRail ?: return
        val header = rail.getHeaderView() ?: return
        val titleView = header.findViewById<TextView>(R.id.nav_rail_section_title)
        val iconView  = header.findViewById<android.widget.ImageView>(R.id.nav_rail_section_icon)
        if (type == null) {
            titleView?.text = getString(R.string.kiosk_title)
            titleView?.setTextColor(ContextCompat.getColor(this, R.color.primary))
            iconView?.setImageResource(R.drawable.ic_kiosk_logo)
            iconView?.setColorFilter(ContextCompat.getColor(this, R.color.primary))
            return
        }
        val color = ContextCompat.getColor(this, railSectionColor(type))
        titleView?.text = type.title
        titleView?.setTextColor(color)
        iconView?.setImageResource(railSectionIcon(type))
        iconView?.setColorFilter(color)
    }

    private fun railSectionColor(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE -> R.color.secondary
        DocumentType.MOVE -> R.color.warning
        DocumentType.WRITEOFF -> R.color.danger
        DocumentType.STOCKIN -> R.color.primary
        DocumentType.PRICE -> R.color.success
    }

    private fun railSectionIcon(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE  -> R.drawable.ic_nav_receive
        DocumentType.MOVE     -> R.drawable.ic_nav_move
        DocumentType.WRITEOFF -> R.drawable.ic_nav_writeoff
        DocumentType.STOCKIN  -> R.drawable.ic_nav_stockin
        DocumentType.PRICE    -> R.drawable.ic_nav_price
    }

    private fun sectionContainerRes(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE  -> R.color.secondary_container
        DocumentType.MOVE     -> R.color.warning_surface
        DocumentType.WRITEOFF -> R.color.danger_container
        DocumentType.STOCKIN  -> R.color.primary_container
        DocumentType.PRICE    -> R.color.success_container
    }

    /**
     * Окрашивает тулбар на телефоне и активный индикатор rail на планшете.
     * Сама боковая навигация остаётся нейтральной, чтобы бренд не выглядел как пункт меню.
     */
    @Suppress("DEPRECATION")
    private fun setToolbarAccent(solidColorRes: Int, containerColorRes: Int? = null) {
        val solidColor = ContextCompat.getColor(this, solidColorRes)
        // Phone — toolbar + AppBarLayout + status bar
        binding.appBarLayout?.setBackgroundColor(solidColor)
        binding.toolbar?.setBackgroundColor(solidColor)
        window.statusBarColor = darken(solidColor, 0.12f)
        // Tablet — нейтральная колонка + цветной pill индикатор активного раздела.
        binding.navRailColumn?.setBackgroundColor(ContextCompat.getColor(this, R.color.surface))
        // Pill-индикатор активной иконки Rail окрашивается в цвет раздела
        navRail?.setItemActiveIndicatorColor(ColorStateList.valueOf(solidColor))
        setCustomNavSelected(itemIdForType(viewModel.selectedType.value))
    }

    private fun darken(color: Int, factor: Float): Int {
        val r = (Color.red(color)   * (1f - factor)).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * (1f - factor)).toInt().coerceIn(0, 255)
        val b = (Color.blue(color)  * (1f - factor)).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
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
        val outboxCount = viewModel.outboxCount.value
        menu.findItem(R.id.action_flush_outbox)?.apply {
            isVisible = showOverflow && outboxCount > 0
            title = "Отправить очередь ($outboxCount)"
        }
        val attentionCount = viewModel.attentionCount.value
        menu.findItem(R.id.action_attention)?.apply {
            isVisible = showOverflow && attentionCount > 0
            title = "Требуют внимания ($attentionCount)"
        }
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_attention -> {
                openAttention()
                true
            }
            R.id.action_flush_outbox -> {
                Toast.makeText(this, "Отправка очереди...", Toast.LENGTH_SHORT).show()
                viewModel.flushOutbox { result ->
                    result.onSuccess { (sent, errors) ->
                        Toast.makeText(this, "Отправлено: $sent, ошибок: $errors", Toast.LENGTH_LONG).show()
                        invalidateOptionsMenu()
                    }.onFailure { e ->
                        Toast.makeText(this, "Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                true
            }
            R.id.action_logout -> {
                confirmExitWithQueue {
                    viewModel.logout()
                    openKiosk("explicit_logout")
                }
                true
            }
            R.id.action_settings -> {
                openSettings()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val touched = findEditTextAt(window.decorView, event.rawX.toInt(), event.rawY.toInt())
            when {
                touched != null -> contextKeyboard.handleTouch(touched)
                !contextKeyboard.contains(event.rawX.toInt(), event.rawY.toInt()) -> contextKeyboard.dismiss()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun findEditTextAt(view: View, rawX: Int, rawY: Int): EditText? {
        if (!view.isShown) return null
        if (view is ViewGroup) {
            for (index in view.childCount - 1 downTo 0) {
                findEditTextAt(view.getChildAt(index), rawX, rawY)?.let { return it }
            }
        }
        if (view !is EditText) return null
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return view.takeIf {
            rawX in location[0]..(location[0] + view.width) &&
                rawY in location[1]..(location[1] + view.height)
        }
    }

    override fun bindContextKeyboard(root: View?) = contextKeyboard.bind(root)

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

    override fun onStart() {
        super.onStart()
        if (!urovoScanReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                urovoScanReceiver,
                IntentFilter(UROVO_SCAN_ACTION),
                ContextCompat.RECEIVER_EXPORTED
            )
            urovoScanReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (urovoScanReceiverRegistered) {
            unregisterReceiver(urovoScanReceiver)
            urovoScanReceiverRegistered = false
        }
        super.onStop()
    }

    override fun onScanDetected(code: String) {
        contextKeyboard.dismiss()
        lifecycleScope.launch {
            if (container.settingsRepository.getSettings().enableScanSound) {
                SoundManager.playBeep()
            }
        }
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (fragment is ScanConsumer) {
            fragment.onScan(code)
        }
    }

    override fun onDestroy() {
        usbSerialScanManager?.stop()
        usbSerialScanManager = null
        usbSerialConfigKey = null
        SoundManager.release()
        super.onDestroy()
    }

    companion object {
        private const val UROVO_SCAN_ACTION = "android.intent.ACTION_DECODE_DATA"
        private const val UROVO_BARCODE_EXTRA = "barcode_string"
    }

    /**
     * Returns true only when the current fragment should be replaced by KioskFragment on logout.
     * Manager-facing screens (documents, settings, product card) are deliberately excluded:
     * a cashier working in a document must not lose their work just because the session timer fired.
     */
    private fun shouldRedirectToKiosk(): Boolean {
        val f = supportFragmentManager.findFragmentById(R.id.fragment_container)
        return f !is KioskFragment &&
               f !is DocumentListFragment &&
               f !is DocumentEditorFragment &&
               f !is SettingsFragment &&
               f !is ProductCardFragment
    }

    fun openKiosk(flowReason: String = "explicit") {
        container.logAppFlow("open_kiosk reason=$flowReason")
        supportFragmentManager.commit(allowStateLoss = supportFragmentManager.isStateSaved) {
            replace(R.id.fragment_container, KioskFragment())
        }
        setNavVisible(false)
        setAppBarVisible(false)
        setTitle(getString(R.string.kiosk_title))
        supportActionBar?.subtitle = null
        setToolbarAccent(R.color.primary, android.R.color.white)
        updateRailHeader(null)
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
        invalidateOptionsMenu()
    }

    fun openProductCard() {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, ProductCardFragment())
            addToBackStack(ProductCardFragment::class.java.simpleName)
        }
        setNavVisible(false)
        setAppBarVisible(true)
        setTitle("Карточка товара")
        supportActionBar?.subtitle = null
        val t = viewModel.selectedType.value
        setToolbarAccent(railSectionColor(t), sectionContainerRes(t))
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
        setCustomNavSelected(targetItemId)
        supportFragmentManager.commit {
            replace(R.id.fragment_container, DocumentListFragment.newInstance(type.name))
        }
        setNavVisible(true)
        setAppBarVisible(true)
        setTitle(type.title)
        supportActionBar?.subtitle = null
        setToolbarAccent(railSectionColor(type), sectionContainerRes(type))
        updateRailHeader(type)
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
        invalidateOptionsMenu()
    }

    /**
     * Открывает редактор документа.
     * [documentName] и [documentType] используются для заголовка тулбара, чтобы
     * сотрудник всегда видел с каким документом он работает.
     */
    fun openDocumentEditor(
        documentId: String,
        documentName: String = "",
        documentType: ru.whstock.app.domain.model.DocumentType? = null
    ) {
        val t = documentType ?: viewModel.selectedType.value
        container.logAppFlow(
            "doc_open docId=$documentId type=${t.name} name=${documentName.trim().take(48)}"
        )
        supportFragmentManager.commit {
            replace(R.id.fragment_container, DocumentEditorFragment.newInstance(documentId))
            addToBackStack(DocumentEditorFragment::class.java.simpleName)
        }
        setNavVisible(false)
        setAppBarVisible(true)
        // Тулбар: subtitle = раздел, title = имя документа — менеджер всегда видит контекст
        val accentType = documentType ?: viewModel.selectedType.value
        setTitle(buildDocumentTitle(documentName, documentType))
        supportActionBar?.subtitle = accentType.title
        setToolbarAccent(railSectionColor(accentType), sectionContainerRes(accentType))
        updateRailHeader(accentType)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        invalidateOptionsMenu()
    }

    private fun buildDocumentTitle(name: String, type: ru.whstock.app.domain.model.DocumentType?): String {
        val typeName = type?.title ?: ""
        val trimmed = name.trim()
        val title = if (type != null) {
            stripLeadingDocumentTypeTitle(name, type)
        } else {
            trimmed
        }
        return when {
            title.isNotBlank() -> title
            typeName.isNotBlank() -> typeName
            else -> getString(R.string.document_editor_title)
        }
    }

    fun updateDocumentTitle(name: String, type: ru.whstock.app.domain.model.DocumentType?) {
        val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (currentFragment is DocumentEditorFragment) {
            setTitle(buildDocumentTitle(name, type))
            val accentType = type ?: viewModel.selectedType.value
            supportActionBar?.subtitle = accentType.title
            setToolbarAccent(railSectionColor(accentType), sectionContainerRes(accentType))
        }
    }

    fun openSettings() {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, SettingsFragment())
            addToBackStack(SettingsFragment::class.java.simpleName)
        }
        setNavVisible(false)
        setAppBarVisible(true)
        setTitle(getString(R.string.settings))
        supportActionBar?.subtitle = null
        setToolbarAccent(R.color.primary, android.R.color.white)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        invalidateOptionsMenu()
    }

    fun openAttention() {
        supportFragmentManager.commit {
            replace(R.id.fragment_container, ru.whstock.app.ui.sync.AttentionFragment())
            addToBackStack("AttentionFragment")
        }
        setNavVisible(false)
        setAppBarVisible(true)
        setTitle("Требуют внимания")
        supportActionBar?.subtitle = null
        setToolbarAccent(R.color.danger, R.color.danger_container)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        invalidateOptionsMenu()
    }

    private fun syncChromeWithCurrentFragment() {
        when (supportFragmentManager.findFragmentById(R.id.fragment_container)) {
            is KioskFragment -> {
                setNavVisible(false)
                setAppBarVisible(false)
                setTitle(getString(R.string.kiosk_title))
                supportActionBar?.subtitle = null
                setToolbarAccent(R.color.primary, android.R.color.white)
                updateRailHeader(null)
                supportActionBar?.setDisplayHomeAsUpEnabled(false)
            }
            is DocumentListFragment -> {
                val t = viewModel.selectedType.value
                setNavVisible(true) // nav rail всегда виден на экране документов (только менеджеры сюда попадают)
                setAppBarVisible(true)
                setTitle(t.title)
                supportActionBar?.subtitle = null
                setToolbarAccent(railSectionColor(t), sectionContainerRes(t))
                updateRailHeader(t)
                supportActionBar?.setDisplayHomeAsUpEnabled(false)
            }
            is DocumentEditorFragment -> {
                setNavVisible(false)
                setAppBarVisible(true)
                val editorFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
                        as? ru.whstock.app.ui.documents.DocumentEditorFragment
                val doc = editorFragment?.currentDocument()
                val editorTitle = if (doc != null) buildDocumentTitle(doc.name, doc.type)
                                  else getString(R.string.document_editor_title)
                val accentType = doc?.type ?: viewModel.selectedType.value
                setTitle(editorTitle)
                supportActionBar?.subtitle = accentType.title
                setToolbarAccent(railSectionColor(accentType), sectionContainerRes(accentType))
                updateRailHeader(accentType)
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
            is SettingsFragment -> {
                setNavVisible(false)
                setAppBarVisible(true)
                setTitle(getString(R.string.settings))
                supportActionBar?.subtitle = null
                setToolbarAccent(R.color.primary, android.R.color.white)
                updateRailHeader(viewModel.selectedType.value)
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
            is ProductCardFragment -> {
                setNavVisible(false)
                setAppBarVisible(true)
                setTitle("Карточка товара")
                supportActionBar?.subtitle = null
                val t = viewModel.selectedType.value
                setToolbarAccent(railSectionColor(t), sectionContainerRes(t))
                updateRailHeader(t)
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
            is ru.whstock.app.ui.sync.AttentionFragment -> {
                setNavVisible(false)
                setAppBarVisible(true)
                setTitle("Требуют внимания")
                supportActionBar?.subtitle = null
                setToolbarAccent(R.color.danger, R.color.danger_container)
                updateRailHeader(viewModel.selectedType.value)
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
            }
        }
        invalidateOptionsMenu()
    }

    private fun observeNavBadge(itemId: Int, flow: StateFlow<Int>) {
        lifecycleScope.launch {
            flow.collect { count ->
                updateCustomNavBadge(itemId, count)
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

    private fun itemIdForType(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE -> R.id.nav_receive
        DocumentType.MOVE -> R.id.nav_move
        DocumentType.WRITEOFF -> R.id.nav_writeoff
        DocumentType.STOCKIN -> R.id.nav_stockin
        DocumentType.PRICE -> R.id.nav_price
    }

    fun showLoginDialog(customerMode: Boolean = false) {
        if (managerLoginDialog?.isShowing == true || employeeLoginDialog?.isShowing == true) return
        val loginBinding = DialogLoginBinding.inflate(layoutInflater)
        val passwordInput = loginBinding.passwordInput
        val passwordLayout = loginBinding.passwordLayout
        val errorText = loginBinding.loginError
        val subtitle = loginBinding.loginSubtitle
        val cancelBtn = loginBinding.loginCancelButton
        val confirmBtn = loginBinding.loginConfirmButton

        if (customerMode) {
            subtitle.text = "Временный доступ к режиму менеджера"
        } else {
            subtitle.text = "Сканируйте QR сотрудника или введите PIN"
            passwordLayout.hint = "QR или PIN"
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(loginBinding.root)
            .create()
        managerLoginDialog = dialog
        var autoSubmitJob: Job? = null
        dialog.setOnDismissListener {
            autoSubmitJob?.cancel()
            contextKeyboard.dismiss()
            managerLoginDialog = null
        }

        // Скрыть стандартные кнопки диалога — используем свои внутри layout
        dialog.show()

        val attemptLogin = attemptLogin@{
            if (!confirmBtn.isEnabled) return@attemptLogin
            val password = passwordInput.text.toString()
            confirmBtn.isEnabled = false
            confirmBtn.text = "Проверка…"
            errorText.isVisible = false
            passwordLayout.error = null

            lifecycleScope.launch {
                val employee = if (!customerMode) {
                    container.settingsRepository.verifyEmployeeByPinOrQr(password)
                } else {
                    null
                }
                val managerPinOk = if (!customerMode && employee == null) {
                    container.settingsRepository.verifyManagerPassword(password)
                } else {
                    false
                }
                if (!customerMode) {
                    container.logAppFlow(
                        "manager_login_attempt employee=${employee != null} managerPin=$managerPinOk inputLen=${password.length} digitCount=${password.count { it.isDigit() }}"
                    )
                }
                val ok = if (!customerMode) {
                    employee != null || managerPinOk
                } else {
                    container.settingsRepository.verifyManagerPassword(password)
                }
                confirmBtn.isEnabled = true
                confirmBtn.text = "Войти"
                if (ok) {
                    dialog.dismiss()
                    if (customerMode) {
                        viewModel.enableTemporaryManagerMode(true)
                        invalidateOptionsMenu()
                    } else {
                        viewModel.loginSuccess()
                        employee?.let { viewModel.loginEmployee(it) }
                    }
                    if (!customerMode && supportFragmentManager.findFragmentById(R.id.fragment_container) is KioskFragment) {
                        openDocumentList(DocumentType.RECEIVE)
                    }
                } else {
                    errorText.isVisible = true
                    passwordLayout.error = " " // показывает красную рамку без дублирования текста
                    if (!customerMode) {
                        errorText.text = "QR/PIN не распознан. Проверьте код или обратитесь к администратору."
                    }
                    passwordInput.selectAll()
                    passwordInput.requestFocus()
                }
            }
        }

        cancelBtn.setOnClickListener { dialog.dismiss() }
        confirmBtn.setOnClickListener { attemptLogin() }
        passwordInput.doAfterTextChanged { value ->
            val digitCount = value?.count { it.isDigit() } ?: 0
            if (digitCount < 4) return@doAfterTextChanged
            autoSubmitJob?.cancel()
            autoSubmitJob = lifecycleScope.launch {
                delay(250)
                passwordInput.post { attemptLogin() }
            }
        }

        // Нажатие Enter на клавиатуре = "Войти"
        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                attemptLogin()
                true
            } else {
                false
            }
        }
        passwordInput.setOnKeyListener { _, keyCode, event ->
            val submitKey = keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            if (submitKey && event.action == KeyEvent.ACTION_DOWN) {
                attemptLogin()
                true
            } else {
                false
            }
        }

        prepareLoginInput(dialog, passwordInput)
    }

    private fun prepareLoginInput(dialog: androidx.appcompat.app.AlertDialog, passwordInput: EditText) {
        // Диалог должен целиком оставаться на экране терминала. Экранная клавиатура
        // открывается только по явному касанию поля; HID/QR-сканер продолжает вводить
        // символы в уже сфокусированное поле при скрытой клавиатуре.
        passwordInput.showSoftInputOnFocus = !contextKeyboard.enabled
        passwordInput.setOnClickListener {
            if (contextKeyboard.enabled) contextKeyboard.showFor(passwordInput)
        }
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        )
        passwordInput.requestFocus()
        passwordInput.post {
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(passwordInput.windowToken, 0)
        }
    }

    fun showEmployeeLoginDialog() {
        if (employeeLoginDialog?.isShowing == true || managerLoginDialog?.isShowing == true) return
        val loginBinding = DialogLoginBinding.inflate(layoutInflater)
        val passwordInput = loginBinding.passwordInput
        val passwordLayout = loginBinding.passwordLayout
        val errorText = loginBinding.loginError
        val subtitle = loginBinding.loginSubtitle
        val cancelBtn = loginBinding.loginCancelButton
        val confirmBtn = loginBinding.loginConfirmButton

        subtitle.text = "Сканируйте QR сотрудника или введите PIN"
        passwordLayout.hint = "QR или PIN"

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(loginBinding.root)
            .create()
        employeeLoginDialog = dialog
        dialog.setOnDismissListener {
            contextKeyboard.dismiss()
            employeeLoginDialog = null
        }
        dialog.show()

        val attemptLogin = {
            val code = passwordInput.text.toString()
            confirmBtn.isEnabled = false
            confirmBtn.text = "Проверка…"
            errorText.isVisible = false
            passwordLayout.error = null

            lifecycleScope.launch {
                val employee = container.settingsRepository.verifyEmployeeByPinOrQr(code)
                confirmBtn.isEnabled = true
                confirmBtn.text = "Войти"
                if (employee != null) {
                    viewModel.loginEmployee(employee)
                    dialog.dismiss()
                    Toast.makeText(this@MainActivity, "Сотрудник: ${employee.name}", Toast.LENGTH_SHORT).show()
                } else {
                    errorText.text = "Сотрудник не найден. Проверьте QR/PIN."
                    errorText.isVisible = true
                    passwordLayout.error = " "
                    passwordInput.selectAll()
                    passwordInput.requestFocus()
                }
            }
        }

        cancelBtn.setOnClickListener { dialog.dismiss() }
        confirmBtn.setOnClickListener { attemptLogin() }
        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                attemptLogin()
                true
            } else {
                false
            }
        }
        passwordInput.setOnKeyListener { _, keyCode, event ->
            val submitKey = keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            if (submitKey && event.action == KeyEvent.ACTION_DOWN) {
                attemptLogin()
                true
            } else {
                false
            }
        }
        prepareLoginInput(dialog, passwordInput)
    }
}
