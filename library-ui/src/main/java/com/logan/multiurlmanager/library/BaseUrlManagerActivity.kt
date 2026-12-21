package com.logan.multiurlmanager.library

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.util.SparseArray
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.logan.multiurlmanager.library.adapter.BaseUrlAdapter
import com.logan.multiurlmanager.library.bean.BaseUrl
import com.logan.multiurlmanager.library.bean.BaseUrlSection
import com.logan.multiurlmanager.library.internal.ConfigurationTransferState
import com.logan.multiurlmanager.library.internal.ConfigurationTransferUi
import com.logan.multiurlmanager.library.internal.StateCodec
import com.logan.multiurlmanager.library.internal.UrlRules
import java.util.regex.Pattern

/** 页面只编辑草稿；磁盘提交由管理器串行执行。 */
class BaseUrlManagerActivity : AppCompatActivity() {
    /** 保留旋转期间的草稿和异步提交结果，避免重建页面时重复写入。 */
    class EditorState : ViewModel() {
        var query = ""
        // 搜索折叠状态只属于当前关键词，清空搜索后恢复用户原有的折叠偏好。
        val searchCollapsed = mutableSetOf<String>()
        var draft: UrlSnapshot? = null
        fun edit(manager: BaseUrlManager, block: UrlEditor.() -> Unit): Boolean {
            val base = draft ?: return false
            if (saving || manager.isReadOnly) return false
            return try {
                // 从上次未保存的草稿继续，不能重新取已提交状态。只有整步成功才替换页面持有的副本。
                draft = manager.beginEdit(base).apply(block).snapshot()
                invalidKey = null
                true
            } catch (_: UrlException) { false }
        }

        fun submit(manager: BaseUrlManager, value: UrlSnapshot) {
            saving = true
            manager.saveAsync(value) {
                saving = false
                result = it
                observer?.invoke()
            }
        }
        var original: String? = null
        var saving = false
        var result: SaveResult? = null
        var observer: (() -> Unit)? = null
        var form: Bundle? = null
        var lastKey: String? = null
        var reloadResult: Result<UrlSnapshot>? = null
        var collapsedGroups = mutableSetOf<String>()
        var summaryExpanded = false
        var invalidKey: String? = null
        var presentationRestored = false
        var knownKeys = linkedSetOf<String>()
    }

    private val cache by lazy { DraftCache(this) }
    private var waiting: Subscription? = null
    private var pendingRestore: Bundle? = null
    private val editor by lazy { ViewModelProvider(this)[EditorState::class.java] }
    private val transfer by lazy { ViewModelProvider(this)[ConfigurationTransferState::class.java] }
    private val manager get() = BaseUrlManager.instance
    private lateinit var listAdapter: BaseUrlAdapter
    private lateinit var environmentSpinner: Spinner
    private lateinit var status: TextView
    private var bindingSpinner = false
    private var customRegex: Pattern? = null
    private var originalSnapshot: UrlSnapshot? = null
    private var configurationError = false
    private val dialogs = mutableSetOf<AlertDialog>()
    private val configurationListener = UrlChangeListener { _, _ -> renderUrls() }

    private val exchange = ConfigurationTransferCoordinator(
        this, { editor }, { transfer }, { customRegex }, { configurationError },
        { renderUrls() }, { render() }, ::businessTitle, ::fitsImportBudget, ::showError,
        { dialog, cleanup -> dialog.showManaged(cleanup) }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 用同一次读取决定是否创建草稿和注册就绪回调。如果加载在两次判断之间完成，
        // 页面既可能没有草稿，也可能错过回调。模式确定前暂存原始恢复数据，避免只读页展示旧草稿。
        val initialManager = manager
        if (initialManager == null) pendingRestore = savedInstanceState
        val restored = try {
            if (initialManager == null || initialManager.isReadOnly) null
            else savedInstanceState?.getString("draftToken")?.let(cache::restore) ?: savedInstanceState
        } catch (_: Exception) {
            configurationError = true
            null
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.base_url_manager_activity)
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = intent.getStringExtra(KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: getString(R.string.base_url_title)
        val root = findViewById<View>(R.id.root_layout)
        val topBar = findViewById<View>(R.id.topBarContainer)
        val actions = findViewById<View>(R.id.actionPanel)
        configureSystemBars(root, actions != null)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // 底栏延伸到手势区，保留旧宿主自定义布局的根容器安全区。
            view.updatePadding(left = bars.left, top = 0, right = bars.right, bottom = if (actions == null) bars.bottom else 0)
            actions?.updatePadding(bottom = bars.bottom)
            // 顶部安全区由 Toolbar 容器绘制，避免透明状态栏透出列表底色。
            topBar.updatePadding(top = bars.top)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            findViewById<android.widget.LinearLayout>(R.id.editorControls)?.apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                for (index in 0 until childCount) {
                    val params = getChildAt(index).layoutParams as android.widget.LinearLayout.LayoutParams
                    params.width = 0
                    params.weight = 1f
                    if (index > 0) {
                        params.topMargin = 0
                        params.marginStart = resources.getDimensionPixelSize(R.dimen.base_url_control_gap)
                    }
                }
            }
        }
        environmentSpinner = findViewById(R.id.environmentSpinner)
        status = findViewById(R.id.statusText)
        listAdapter = BaseUrlAdapter(mutableListOf()).apply {
            sourceLabel = { value ->
                val defaults = editor.draft?.environmentId?.let { defaultEnvironment(it) }?.urls.orEmpty()
                getString(
                    when {
                        value.select && defaults.none {
                            it.configKey == value.configKey && it.url == value.url && it.select
                        } -> R.string.base_url_override
                        defaults.any {
                            it.configKey == value.configKey && it.url == value.url
                        } -> R.string.base_url_default
                        else -> R.string.base_url_custom
                    }
                )
            }
            onSelect = { value -> editDraft { select(value.configKey, value.url) } }
            required = { key -> editor.draft?.let { draft ->
                draft.environments.single { it.id == draft.environmentId }.requiredKeys.contains(key)
            } == true }
            if (manager?.isReadOnly != true) onServiceAction = { key ->
                editor.lastKey = key
                showAddressForm()
            }
            onActions = { _, value -> showActions(value) }
            groupTitle = { key -> businessTitle(key) }
            groupSummary = { key ->
                val selected = editor.draft?.urls?.firstOrNull { it.configKey == key && it.select }?.url
                val value = selected ?: getString(R.string.base_url_no_selection)
                if (collapsed(key)) getString(R.string.base_url_group_collapsed, value)
                else if (selected == null) value else ""
            }
            isGroupCollapsed = { key -> collapsed(key) }
            onToggleGroup = { key ->
                val id = groupId(key)
                val collapsed = if (editor.query.isEmpty()) editor.collapsedGroups else editor.searchCollapsed
                if (!collapsed.remove(id)) collapsed.add(id)
                renderUrls()
            }
        }
        val candidatesView = findViewById<RecyclerView>(R.id.recyclerView).apply {
            layoutManager = LinearLayoutManager(this@BaseUrlManagerActivity)
            // 快速清空搜索时，删除动画会让同一候选的新旧两行同时留在视图树中。
            itemAnimator = null
            adapter = listAdapter
        }
        if (initialManager != null && editor.draft == null) {
            try {
                // 固定模式不能恢复普通模式遗留的草稿，否则只读页面会展示不生效的地址。
                editor.draft = if (initialManager.isReadOnly) initialManager.snapshot()
                    else restored?.getBundle(STATE_DRAFT)?.let(::restoreDraft) ?: initialManager.snapshot()
                editor.original = if (initialManager.isReadOnly) editor.draft?.let(StateCodec::encode)
                    else restored?.getString(STATE_ORIGINAL) ?: editor.draft?.let(StateCodec::encode)
            } catch (_: Exception) {
                // 损坏的恢复数据不能静默替换成已提交状态，避免用户误以为草稿仍在。
                configurationError = true
            }
        }
        try {
            originalSnapshot = editor.original?.let(StateCodec::decode)
        } catch (_: Exception) {
            configurationError = true
        }
        if (initialManager != null && !editor.presentationRestored) {
            editor.collapsedGroups.addAll(restored?.getStringArrayList(STATE_COLLAPSED).orEmpty())
            editor.summaryExpanded = restored?.getBoolean(STATE_SUMMARY) ?: false
            editor.invalidKey = restored?.getString(STATE_INVALID_KEY)
            editor.knownKeys.addAll(restored?.getStringArrayList(STATE_KNOWN_KEYS).orEmpty())
            editor.presentationRestored = true
        }
        try {
            intent.getStringExtra(KEY_REGEX)?.let { customRegex = Pattern.compile(it) }
        } catch (_: Exception) {
            configurationError = true
        }
        environmentSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                val draft = editor.draft ?: return
                val target = draft.environments.getOrNull(position)?.id ?: return
                if (!bindingSpinner && !editor.saving && !transfer.busy && manager?.isReadOnly != true && target != draft.environmentId) {
                    editor.draft = draft.copy(environmentId = target)
                    editor.invalidKey = null
                    renderUrls(environmentChanged = true)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
        if (editor.form == null && manager?.isReadOnly != true) {
            editor.form = restored?.getBundle(STATE_FORM)
        }
        if (editor.lastKey == null) {
            editor.lastKey = restored?.getString(STATE_KEY)
        }
        findViewById<View>(R.id.btnSave).apply {
            pressFeedback()
            setOnClickListener { save() }
        }
        findViewById<View>(R.id.cancelEditing)?.apply {
            pressFeedback()
            setOnClickListener { cancelEditing() }
        }
        findViewById<EditText>(R.id.serviceSearch)?.apply {
            setText(editor.query)
            doAfterTextChanged {
                val next = it.toString().trim()
                if (editor.query != next) {
                    editor.searchCollapsed.clear()
                    editor.query = next
                    renderUrls(environmentChanged = true)
                    candidatesView.scrollToPosition(0)
                }
            }
        }
        if (initialManager == null) {
            // 冷启动可能先打开管理页再完成安装。就绪后重建，让只读模式、环境和列表按同一状态绑定。
            waiting = runCatching { MultiUrlManager.get() }.getOrNull()?.whenReady {
                if (it == Initialization.Ready && !isFinishing && !isDestroyed) recreate()
            }
        }
        findViewById<View>(R.id.changeSummaryToggle)?.setOnClickListener {
            editor.summaryExpanded = !editor.summaryExpanded
            renderUrls()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancelEditing()
        })
        if (initialManager != null && !transfer.initialized) {
            transfer.initialized = true
            if (restored?.getBoolean(STATE_TRANSFER_PENDING) == true) {
                transfer.outcome = ConfigurationTransferState.Outcome.Notice(R.string.base_url_transfer_restart)
            }
        }
        render()
        if (!configurationError && editor.form != null && manager?.isReadOnly != true) {
            showAddressForm(restoring = true)
        }
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars(root: View, hasActionPanel: Boolean) {
        val topColor = TypedValue().also {
            theme.resolveAttribute(R.attr.base_url_toolbar_bg_color, it, true)
        }.data
        val bottomColor = if (hasActionPanel) topColor else TypedValue().also {
            theme.resolveAttribute(R.attr.base_url_bg_color, it, true)
        }.data
        window.statusBarColor = Color.TRANSPARENT
        // Android 7 不支持深色导航图标，使用深色背景保证系统按键可见。
        window.navigationBarColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Color.TRANSPARENT
        } else {
            Color.rgb(23, 36, 61)
        }
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = ColorUtils.calculateLuminance(topColor) > 0.5
            isAppearanceLightNavigationBars = ColorUtils.calculateLuminance(bottomColor) > 0.5
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onStart() {
        super.onStart()
        manager?.addListener(configurationListener)
        editor.observer = { consumeResult() }
        consumeResult()
        transfer.observer = { consumeTransfer() }
        consumeTransfer()
        renderUrls()
    }

    override fun onStop() {
        // 暂停回调到页面；异步结果仍保存在 ViewModel，由下一次 onStart 消费。
        editor.observer = null
        transfer.observer = null
        manager?.removeListener(configurationListener)
        super.onStop()
    }

    override fun onDestroy() {
        // 重建只释放旧窗口，表单状态由 ViewModel 保留；移除回调避免清空新页面的表单。
        dialogs.forEach { dialog ->
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
        waiting?.close()
        if (isFinishing) cache.clear()
        dialogs.clear()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingRestore?.let {
            outState.putAll(it)
            super.onSaveInstanceState(outState)
            return
        }
        val state = Bundle()
        writeEditorState(state, editor.draft)
        if (ConfigurationTransferUi.fitsRestorationBudget(state)) outState.putAll(state)
        else outState.putString("draftToken", runCatching { cache.save(state) }.getOrDefault("unavailable"))
        super.onSaveInstanceState(outState)
    }

    private fun writeEditorState(outState: Bundle, draft: UrlSnapshot?) {
        draft?.let { outState.putBundle(STATE_DRAFT, storeDraft(it)) }
        outState.putString(STATE_ORIGINAL, editor.original)
        outState.putBundle(STATE_FORM, editor.form)
        outState.putString(STATE_KEY, editor.lastKey)
        outState.putStringArrayList(STATE_COLLAPSED, ArrayList(editor.collapsedGroups))
        outState.putStringArrayList(STATE_KNOWN_KEYS, ArrayList(editor.knownKeys))
        outState.putBoolean(STATE_SUMMARY, editor.summaryExpanded)
        outState.putString(STATE_INVALID_KEY, editor.invalidKey)
        outState.putBoolean(STATE_TRANSFER_PENDING, transfer.stage != ConfigurationTransferState.Stage.IDLE)
    }

    private fun fitsImportBudget(draft: UrlSnapshot): Boolean {
        val state = Bundle()
        writeEditorState(state, draft)
        val hierarchy = SparseArray<Parcelable>()
        window.decorView.saveHierarchyState(hierarchy)
        state.putSparseParcelableArray("viewHierarchy", hierarchy)
        if (!ConfigurationTransferUi.fitsRestorationBudget(state)) return false
        // 保存后重新打开时，原始快照也会变为导入后的大配置；必须同时覆盖这份恢复状态。
        state.putString(STATE_ORIGINAL, StateCodec.encode(draft))
        return ConfigurationTransferUi.fitsRestorationBudget(state)
    }

    private fun storeDraft(draft: UrlSnapshot) = Bundle().apply {
        putLong(KEY_REVISION, draft.revision)
        putString(KEY_ENVIRONMENT_ID, draft.environmentId)
        // Bundle 同时支持进程重建；不将尚未保存的草稿写入正式配置文件。
        putParcelableArrayList(
            "environments",
            ArrayList(draft.environments.map { env ->
                Bundle().apply {
                    putString("id", env.id)
                    putString("name", env.name)
                    putStringArrayList("requiredKeys", ArrayList(env.requiredKeys))
                    putParcelableArrayList("urls", ArrayList(env.urls))
                }
            })
        )
    }

    @Suppress("DEPRECATION")
    private fun restoreDraft(bundle: Bundle): UrlSnapshot {
        val environments = requireNotNull(bundle.getParcelableArrayList<Bundle>("environments")).map { env ->
            UrlEnvironment(
                requireNotNull(env.getString("id")),
                requireNotNull(env.getString("name")),
                requireNotNull(env.getParcelableArrayList<BaseUrl>("urls")),
                env.getStringArrayList("requiredKeys").orEmpty().toSet()
            )
        }
        return UrlSnapshot(
            bundle.getLong(KEY_REVISION),
            requireNotNull(bundle.getString(KEY_ENVIRONMENT_ID)),
            environments
        )
    }

    private fun normalized(value: BaseUrl): BaseUrl = UrlRules.normalize(value).also {
        require(customRegex?.matcher(it.url)?.matches() != false) { "Custom URL rule rejected the address" }
    }

    private fun render() {
        val draft = editor.draft
        // 绑定选项时产生的选择回调不能被当作用户切换环境。
        bindingSpinner = true
        environmentSpinner.adapter = spinnerAdapter(draft?.environments?.map { it.name }.orEmpty())
        environmentSpinner.setSelection(
            draft?.environments?.indexOfFirst { it.id == draft.environmentId }?.coerceAtLeast(0) ?: 0
        )
        bindingSpinner = false
        renderUrls()
    }

    private fun renderUrls(environmentChanged: Boolean = false) {
        val draft = editor.draft
        val environment = draft?.environments?.firstOrNull { it.id == draft.environmentId }
        val sections = mutableListOf<BaseUrlSection>()
        val query = editor.query
        val grouped = environment?.urls.orEmpty().groupBy { it.configKey }
        businessKeys().forEach { key ->
            val candidates = grouped[key].orEmpty()
            val matches = if (businessTitle(key).contains(query, true)) candidates else
                candidates.filter { it.url.contains(query, true) || it.remark.orEmpty().contains(query, true) }
            if (matches.isEmpty() && !businessTitle(key).contains(query, true)) return@forEach
            sections += BaseUrlSection(headerText = key)
            if (!collapsed(key)) {
                sections += matches
                    .map { BaseUrlSection(baseUrl = it.copy()) }
            }
        }
        if (environmentChanged) {
            listAdapter.replaceEnvironment(sections)
        } else {
            listAdapter.setNewInstance(sections)
        }
        listAdapter.refreshGroupHeaders()
        val current = manager?.configuration()
        val switching = current?.activeEnvironmentId != draft?.environmentId
        val label = when {
            manager?.isReadOnly == true -> R.string.base_url_fixed_environment
            switching -> R.string.base_url_draft_environment
            else -> R.string.base_url_current
        }
        val applied = findViewById<TextView>(R.id.activeEnvironmentText)
        applied?.visibility = if (switching) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.draftEnvironmentLabel)?.setText(label)
        environmentSpinner.contentDescription = getString(label)
        applied?.text = getString(
            R.string.base_url_active_environment, current?.current?.name.orEmpty()
        )
        val statusMessage = when {
            configurationError -> R.string.base_url_restore_error
            draft == null || manager == null -> R.string.base_url_not_initialized
            editor.saving -> R.string.base_url_saving
            transfer.busy -> R.string.base_url_transfer_working
            manager?.isReadOnly == true -> R.string.base_url_read_only
            sections.isEmpty() && query.isNotEmpty() -> R.string.base_url_empty_search
            sections.isEmpty() -> R.string.base_url_empty
            else -> R.string.base_url_actions_hint
        }
        status.setText(statusMessage)
        status.visibility = if (statusMessage == R.string.base_url_actions_hint) View.GONE else View.VISIBLE
        val ready = !editor.saving && !transfer.busy && !configurationError && draft != null && manager != null
        val enabled = ready && manager?.isReadOnly != true
        environmentSpinner.isEnabled = enabled
        val invalid = editor.invalidKey?.takeIf { key -> environment?.urls?.none { it.configKey == key && it.select } == true }
        findViewById<TextView>(R.id.validationText)?.apply {
            visibility = if (invalid == null) View.GONE else View.VISIBLE
            text = invalid?.let { getString(R.string.base_url_missing_required, businessTitle(it)) }.orEmpty()
        }
        val baseline = originalSnapshot
        val changes = if (!configurationError && draft != null && baseline != null) {
            changeSummary(baseline, draft)
        } else emptyList()
        val summaryToggle = findViewById<TextView>(R.id.changeSummaryToggle)
        val summaryText = findViewById<TextView>(R.id.changeSummaryText)
        val summaryScroll = findViewById<View>(R.id.changeSummaryScroll)
        // 旧宿主覆盖布局时仍可使用原地址列表，不能因为缺少新摘要区域而变成空白。
        if (changes.isEmpty() || summaryToggle == null || summaryText == null || summaryScroll == null) {
            editor.summaryExpanded = false
        }
        findViewById<TextView>(R.id.btnSave).apply {
            isEnabled = enabled
            setText(if (editor.saving) R.string.base_url_saving else R.string.base_url_save)
            alpha = if (!enabled) .65f else 1f
        }
        findViewById<View>(R.id.serviceSearch)?.visibility = if (editor.summaryExpanded) View.GONE else View.VISIBLE
        summaryToggle?.apply {
            val entering = visibility != View.VISIBLE && changes.isNotEmpty()
            visibility = if (changes.isEmpty()) View.GONE else View.VISIBLE
            animate().cancel()
            alpha = 1f
            if (entering && isInTouchMode && isLaidOut) {
                alpha = 0f
                animate().alpha(1f).setInterpolator(easeOut).setDuration(160)
            }
            text = if (changes.isEmpty()) getString(R.string.base_url_no_changes)
                else if (editor.summaryExpanded) resources.getQuantityString(
                    R.plurals.base_url_hide_changes, changes.size, changes.size
                ) else getString(R.string.base_url_review_changes, changes.size)
            isEnabled = ready && changes.isNotEmpty()
            isFocusable = changes.isNotEmpty()
        }
        summaryText?.text = changes.joinToString("\n\n")
        summaryScroll?.visibility = if (editor.summaryExpanded) View.VISIBLE else View.GONE
        findViewById<View>(R.id.recyclerView).visibility = if (editor.summaryExpanded) View.GONE else View.VISIBLE
        invalidateOptionsMenu()
    }

    private fun environmentName(snapshot: UrlSnapshot): String =
        snapshot.environments.firstOrNull { it.id == snapshot.environmentId }?.name ?: snapshot.environmentId

    private fun businessTitle(key: String): String {
        val name = manager?.businessName(key) ?: key
        return if (name == key) key else "$name · $key"
    }

    private fun collapsed(key: String) = groupId(key) in
        (if (editor.query.isEmpty()) editor.collapsedGroups else editor.searchCollapsed)

    // 用环境 ID 的长度划定边界，防止不同的环境与业务组合拼出相同的折叠键。
    private fun groupId(key: String): String = "${editor.draft?.environmentId?.length}:${editor.draft?.environmentId}$key"

    /** 对照进入编辑时的完整状态，包含当前未展示环境的候选和备注修改。 */
    private fun changeSummary(previous: UrlSnapshot, next: UrlSnapshot) = UrlEditor.changes(previous, next).map { change ->
        val env = next.environments.find { it.id == change.environmentId }
        val location = getString(R.string.base_url_change_location, env?.name ?: change.environmentId)
        val title = change.service?.let(::businessTitle)
        when (change.kind) {
            Change.Kind.SWITCH -> getString(R.string.base_url_change_environment, environmentName(previous), environmentName(next))
            Change.Kind.ENVIRONMENT -> getString(R.string.base_url_changed_env, change.before ?: "—", change.after ?: "—")
            Change.Kind.SELECTION -> getString(R.string.base_url_change_selection, location, title,
                change.before ?: getString(R.string.base_url_no_selection), change.after ?: getString(R.string.base_url_no_selection))
            Change.Kind.ADDED -> getString(R.string.base_url_change_added, location, title, change.after)
            Change.Kind.REMOVED -> getString(R.string.base_url_change_removed, location, title, change.before)
            Change.Kind.REMARK -> getString(R.string.base_url_change_remark, location, title, change.url,
                change.before.orEmpty(), change.after.orEmpty())
        }
    }

    private fun editDraft(block: UrlEditor.() -> Unit): Boolean {
        val store = manager ?: return false
        if (transfer.busy || configurationError || !editor.edit(store, block)) return false
        renderUrls()
        return true
    }

    private fun spinnerAdapter(items: List<String>) = ArrayAdapter(this, android.R.layout.simple_spinner_item, items).apply {
        setDropDownViewResource(R.layout.base_url_spinner_dropdown_item)
    }

    private fun changeUrls(update: (List<BaseUrl>) -> List<BaseUrl>): Boolean {
        if (editor.saving || transfer.busy || configurationError || manager?.isReadOnly == true) return false
        val draft = editor.draft ?: return false
        return try {
            val urls = update(draft.urls)
            // 只替换当前环境；其他环境的未保存修改继续保留在同一份草稿中。
            editor.draft = draft.copy(environments = draft.environments.map {
                if (it.id == draft.environmentId) it.copy(urls = urls) else it
            })
            renderUrls()
            true
        } catch (_: Exception) {
            showError(getString(R.string.base_url_invalid_url))
            false
        }
    }

    private fun showActions(value: BaseUrl) {
        if (editor.saving || transfer.busy) return
        if (manager?.isReadOnly == true) {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText(value.configKey, value.url))
            return
        }
        val actions = arrayOf(
            getString(R.string.base_url_edit),
            getString(R.string.base_url_delete),
            getString(R.string.base_url_copy)
        ) + if (editor.draft?.let { defaultEnvironment(it.environmentId) } != null)
            arrayOf(getString(R.string.base_url_restore_key)) else emptyArray<String>()
        AlertDialog.Builder(this)
            .setTitle(value.configKey)
            .setItems(actions) { _, action ->
                when (action) {
                    0 -> edit(value)
                    1 -> AlertDialog.Builder(this)
                        .setMessage(
                            if (value.select) R.string.base_url_delete_selected
                            else R.string.base_url_delete_confirm
                        )
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            changeUrls { urls ->
                                urls.filterNot {
                                    it.configKey == value.configKey && it.url == value.url
                                }
                            }
                        }
                        .create().showManaged()
                    3 -> editDraft { restoreService(value.configKey) }
                    2 -> (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText(value.configKey, value.url))
                }
            }
            .create().showManaged()
    }

    private fun businessKeys(): List<String> {
        val environment = editor.draft?.environments?.firstOrNull { it.id == editor.draft?.environmentId }
        editor.knownKeys.addAll(manager?.knownBusinessKeys().orEmpty())
        editor.knownKeys.addAll(environment?.urls?.map { it.configKey }.orEmpty())
        editor.knownKeys.addAll(environment?.requiredKeys.orEmpty())
        return (environment?.urls?.map { it.configKey }.orEmpty() + environment?.requiredKeys.orEmpty() + editor.knownKeys).distinct()
    }

    private fun edit(value: BaseUrl) = showAddressForm(value)

    @Suppress("DEPRECATION")
    private fun showAddressForm(value: BaseUrl? = null, restoring: Boolean = false) {
        if (editor.saving || transfer.busy || configurationError || manager?.isReadOnly == true) return
        val keys = businessKeys()
        if (keys.isEmpty()) return
        val state = if (restoring) {
            editor.form ?: return
        } else {
            Bundle().apply {
                putParcelable("original", value)
                putString("key", value?.configKey ?: editor.lastKey ?: keys.first())
                putString("url", value?.url.orEmpty())
                putString("remark", value?.remark.orEmpty())
            }
        }
        editor.form = state
        val original = state.getParcelable<BaseUrl>("original")
        val form = layoutInflater.inflate(R.layout.base_url_address_form, null)
        val key = form.findViewById<Spinner>(R.id.configKeySpinner)
        val url = form.findViewById<EditText>(R.id.etUrl)
        val remark = form.findViewById<EditText>(R.id.etRemark)
        key.adapter = spinnerAdapter(keys.map(::businessTitle))
        key.setSelection(keys.indexOf(state.getString("key")).coerceAtLeast(0))
        key.isEnabled = original == null
        url.setText(state.getString("url"))
        remark.setText(state.getString("remark"))
        key.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                state.putString("key", keys[position])
                editor.lastKey = keys[position]
            }

            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
        fun retainInput(input: EditText, name: String) {
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    state.putString(name, s.toString())
                }

                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        retainInput(url, "url")
        retainInput(remark, "remark")
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (original == null) R.string.base_url_add_address else R.string.base_url_edit)
            .setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (original == null) R.string.base_url_add else R.string.base_url_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val edited = try {
                    normalized(
                        (original ?: BaseUrl(keys[key.selectedItemPosition], "")).copy(
                            url = url.text.toString(),
                            remark = remark.text.toString()
                        )
                    )
                } catch (_: Exception) {
                    url.error = getString(R.string.base_url_invalid_url)
                    return@setOnClickListener
                }
                val duplicate = editor.draft?.urls.orEmpty().any {
                    it.configKey == edited.configKey && it.url == edited.url &&
                        (original == null || it.url != original.url)
                }
                if (duplicate) {
                    url.error = getString(R.string.base_url_duplicate)
                    return@setOnClickListener
                }
                if (changeUrls { urls ->
                    if (original == null) {
                        UrlRules.upsert(urls, edited)
                    } else {
                        urls.map {
                            if (it.configKey == original.configKey && it.url == original.url) edited
                            else it.copy()
                        }
                    }
                }) {
                    dialog.dismiss()
                }
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.showManaged {
            // 用户主动关闭后不应在重建时重新弹出；销毁页面时不会调用此回调。
            editor.form = null
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.base_url_top_app_bar_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val enabled = editor.draft != null && manager != null && !editor.saving && !transfer.busy && !configurationError && manager?.isReadOnly != true
        menu.findItem(R.id.actionAdd)?.isEnabled = enabled && businessKeys().isNotEmpty()
        menu.findItem(R.id.actionReset)?.isEnabled =
            enabled && editor.draft?.environmentId?.let { defaultEnvironment(it) } != null
        menu.findItem(R.id.actionEnvironments)?.isEnabled = enabled
        menu.findItem(R.id.actionDiagnose)?.isEnabled = manager != null && !configurationError
        menu.findItem(R.id.actionImport)?.isEnabled = enabled
        menu.findItem(R.id.actionExport)?.isEnabled = editor.draft != null && manager != null && !editor.saving && !transfer.busy && !configurationError
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            cancelEditing()
            true
        }
        R.id.actionAdd -> {
            showAddressForm()
            true
        }
        R.id.actionEnvironments -> {
            editor.draft?.let { draft ->
                EnvironmentDialogs(this, { it.showManaged() }) { block ->
                    editDraft(block).also { if (it) render() }
                }.open(draft, defaultEnvironment(draft.environmentId) == null)
            }
            true
        }
        R.id.actionDiagnose -> {
            manager?.let { engine ->
                val table = engine.routingTable()
                val missing = engine.knownBusinessKeys() - table.targets.keys
                showError(getString(R.string.base_url_report, table.environmentId, table.revision,
                    missing.joinToString().ifEmpty { "—" }))
            }
            true
        }
        R.id.actionImport -> {
            exchange.launchImport()
            true
        }
        R.id.actionExport -> {
            exchange.beginExport()
            true
        }
        R.id.actionReset -> {
            editor.draft?.takeIf { manager?.isReadOnly != true }?.let { draft ->
                AlertDialog.Builder(this)
                    .setMessage(R.string.base_url_reset_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val defaults = defaultEnvironment(draft.environmentId) ?: return@setPositiveButton
                        editor.draft = draft.copy(environments = draft.environments.map {
                            if (it.id == defaults.id) defaults else it
                        })
                        renderUrls()
                    }
                    .create().showManaged()
            }
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private fun consumeTransfer() = exchange.consumeTransfer()

    private fun defaultEnvironment(id: String): UrlEnvironment? = try {
        manager?.defaultEnvironment(id)
    } catch (_: NoSuchElementException) {
        null
    }

    private fun save() {
        if (editor.saving || transfer.busy || manager?.isReadOnly == true) return
        val draft = editor.draft ?: return
        val currentManager = manager ?: return
        val environment = draft.environments.first { it.id == draft.environmentId }
        val missing = environment.requiredKeys.firstOrNull { key -> environment.urls.none { it.configKey == key && it.select } }
        if (missing != null) {
            findViewById<EditText>(R.id.serviceSearch)?.text?.clear()
            // 必选项可能被搜索条件或折叠状态隐藏。先恢复可见性，再按新列表的位置滚动。
            editor.invalidKey = missing
            editor.summaryExpanded = false
            editor.collapsedGroups.remove(groupId(missing))
            renderUrls()
            findViewById<RecyclerView>(R.id.recyclerView).scrollToPosition(
                listAdapter.listData.indexOfFirst { it.headerText == missing }.coerceAtLeast(0)
            )
            showError(getString(R.string.base_url_validation_error))
            return
        }
        editor.submit(currentManager, draft)
        renderUrls()
    }

    private fun consumeResult() {
        editor.reloadResult?.let { result ->
            editor.reloadResult = null
            result.onSuccess {
                editor.draft = it
                editor.original = StateCodec.encode(it)
                originalSnapshot = it
                editor.invalidKey = null
                render()
            }.onFailure { showStorageError() }
        }
        val result = editor.result ?: return
        editor.result = null
        renderUrls()
        when (result) {
            is SaveResult.Success -> {
                val selected = ArrayList(result.snapshot.urls.filter { it.select })
                setResult(
                    RESULT_OK,
                    Intent().apply {
                        if (!this@BaseUrlManagerActivity.intent.getBooleanExtra(COMPACT_RESULT, false)) {
                            putParcelableArrayListExtra(KEY_URLS_INFO, selected)
                        }
                        putExtra(KEY_ENVIRONMENT_ID, result.snapshot.environmentId)
                        putExtra(KEY_REVISION, result.snapshot.revision)
                        putExtra(KEY_CHANGED, result.changed)
                    }
                )
                finish()
            }
            is SaveResult.Failure -> {
                if (result.reason == SaveResult.Reason.CONFLICT) {
                    // 不用旧草稿覆盖并发提交；由用户决定是否载入最新配置。
                    AlertDialog.Builder(this)
                        .setMessage(R.string.base_url_conflict)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.base_url_reload) { _, _ ->
                            editor.draft = manager?.snapshot()
                            editor.original = editor.draft?.let(StateCodec::encode)
                            originalSnapshot = editor.draft
                            editor.invalidKey = null
                            render()
                        }
                        .create().showManaged()
                } else if (result.reason == SaveResult.Reason.STORAGE) {
                    showStorageError()
                } else {
                    showError(getString(R.string.base_url_validation_error))
                }
            }
        }
    }

    private fun showStorageError() {
        renderUrls()
        AlertDialog.Builder(this)
            .setMessage(R.string.base_url_storage_error)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.base_url_reload) { _, _ ->
                val currentManager = manager ?: return@setPositiveButton
                editor.saving = true
                renderUrls()
                val state = editor
                currentManager.reloadForEditor { result ->
                    state.saving = false
                    state.reloadResult = result
                    state.observer?.invoke()
                }
            }
            .create().showManaged()
    }

    private fun cancelEditing() {
        if (editor.saving || transfer.busy) return
        val dirty = editor.draft?.let(StateCodec::encode) != editor.original
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(R.string.base_url_discard_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.base_url_discard) { _, _ -> finish() }
            .create().showManaged()
    }

    private fun AlertDialog.showManaged(onDismiss: () -> Unit = {}) {
        dialogs.add(this)
        setOnDismissListener {
            if (dialogs.remove(this)) onDismiss()
        }
        show()
    }

    private fun showError(message: String) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (transfer.stage == ConfigurationTransferState.Stage.IMPORT_SELECTION) {
                    window.decorView.post { consumeTransfer() }
                }
            }
            .create().showManaged()
    }

    companion object {
        private const val STATE_KNOWN_KEYS = "knownBusinessKeys"
        private const val STATE_TRANSFER_PENDING = "transferPending"
        private const val STATE_DRAFT = "draft"
        private const val STATE_ORIGINAL = "original"
        private const val STATE_FORM = "form"
        private const val STATE_KEY = "businessKey"
        private const val STATE_COLLAPSED = "collapsedGroups"
        private const val STATE_SUMMARY = "summaryExpanded"
        private const val STATE_INVALID_KEY = "invalidKey"
        const val KEY_TITLE = "key_title"
        const val KEY_REGEX = "key_regex"
        const val HTTP_URL_REGEX = "^https?://.+"
        const val KEY_URLS_INFO = "key_urls_info"
        const val KEY_ENVIRONMENT_ID = "environment_id"
        const val KEY_REVISION = "revision"
        const val KEY_CHANGED = "changed"

        @JvmStatic
        @JvmOverloads
        fun startBaseUrlManager(activity: Activity, requestCode: Int, bundle: Bundle? = null) {
            activity.startActivityForResult(
                Intent(activity, BaseUrlManagerActivity::class.java).apply { bundle?.let(::putExtras) },
                requestCode
            )
        }

        @JvmStatic
        @JvmOverloads
        fun startBaseUrlManager(fragment: Fragment, requestCode: Int, bundle: Bundle? = null) {
            val context = fragment.context ?: return
            fragment.startActivityForResult(
                Intent(context, BaseUrlManagerActivity::class.java).apply { bundle?.let(::putExtras) },
                requestCode
            )
        }

        @Suppress("DEPRECATION")
        @JvmStatic
        fun parseActivityResult(data: Intent?): List<BaseUrl>? = data?.getParcelableArrayListExtra(KEY_URLS_INFO)
    }
}
