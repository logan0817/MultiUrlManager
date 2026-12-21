package com.logan.multiurlmanager.library

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.logan.multiurlmanager.library.bean.BaseUrl
import com.logan.multiurlmanager.library.internal.FileStateStore
import com.logan.multiurlmanager.library.internal.ConfigurationTransferCodec
import com.logan.multiurlmanager.library.internal.ImportException
import com.logan.multiurlmanager.library.internal.StateStore
import com.logan.multiurlmanager.library.internal.UrlRules
import com.logan.multiurlmanager.library.utils.BaseUrlConfigLoader
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 单进程配置入口。查询返回副本，写入先持久化再发布内存状态。
 *
 * 同步写入方法访问磁盘，应在后台调用；页面使用 [saveAsync]，其回调和变更通知在主线程派发。
 */
class BaseUrlManager internal constructor(
    defaults: List<UrlEnvironment>,
    initial: UrlSnapshot,
    private val store: StateStore,
    private val dispatch: ((() -> Unit) -> Unit) = { task -> Handler(Looper.getMainLooper()).post { task() } }
) : IBaseUrlManager, UrlResolver {
    private val defaults = defaults.map {
        it.copy(urls = it.urls.map { url -> url.copy() }, requiredKeys = it.requiredKeys.toSet())
    }

    @Volatile
    private var storageUncertain = false

    // 兼容 API 的可变快照与 2.0 的只读视图必须来自同一版本。提交时一次构建，
    // 查询路径只读取 published，不按请求复制所有环境，也不对外暴露内部 BaseUrl。
    private class Published(val state: UrlSnapshot) {
        val view = ConfigurationSnapshot(state)
    }

    @Volatile private var published = Published(copy(initial))
    private val state get() = published.state
    private val configurations = MutableStateFlow(published.view)
    private val active = MutableStateFlow(ActiveState(state.environmentId, published.view.routing.targets))
    internal val configurationState = configurations.asStateFlow()
    internal val activeState = active.asStateFlow()
    internal val uncertain get() = storageUncertain
    internal var policy = UrlPolicy()
        private set

    fun configuration() = published.view

    override fun routingTable() = published.view.routing

    internal fun defaultsSnapshot(revision: Long) =
        copy(UrlSnapshot(revision, defaultId ?: defaults.first().id, defaults))

    // 仅在写盘成功或完整重载后调用。两个流分别通知，不能靠拼接它们重建同一版本。
    // 包括备注在内的全量变更发给管理页，网络订阅只关心环境和有效地址。
    private fun publish(next: Published) {
        published = next
        configurations.value = next.view
        val table = next.view.routing
        if (active.value.environmentId != table.environmentId || active.value.urls != table.targets) {
            active.value = ActiveState(table.environmentId, table.targets)
        }
    }

    private val listeners = CopyOnWriteArraySet<UrlChangeListener>()
    private var defaultId: String? = null
    private var fixedEnvironmentId: String? = null
    private var businessNames: Map<String, String> = emptyMap()
    private val executor = Executors.newSingleThreadExecutor()

    /** 固定环境由宿主显式选择；该模式不读取或修改设备中保存的配置。 */
    val isReadOnly: Boolean get() = fixedEnvironmentId != null

    /** 展示名称不参与业务查询或持久化；未配置时返回稳定业务键。 */
    fun businessName(configKey: String): String = businessNames[configKey] ?: configKey

    @Deprecated("Use snapshot() and explicit save")
    override var dynamicUrls: MutableList<BaseUrl>
        get() = snapshot().urls.toMutableList()
        set(value) {
            updateBaseURL(value)
        }

    override val count: Int get() = state.urls.size

    /** 返回隔离副本；revision 必须随草稿保留，保存时用于检测并发编辑。 */
    fun snapshot(): UrlSnapshot = copy(state)

    fun beginEdit() = UrlEditor(this, snapshot())

    /**
     * 供管理页从已有草稿继续编辑。保留原 revision，确保重建页面不会绕过并发冲突检查。
     * 输入应来自同一管理器的快照或草稿。外部文件应经过 [previewImport] 校验。
     */
    fun beginEdit(base: UrlSnapshot) = UrlEditor(this, copy(base))

    /** 可供页面重新添加候选的业务声明；导入文件不能自行扩展此集合。 */
    fun knownBusinessKeys(): Set<String> {
        val current = state
        val definitions = if (isReadOnly) current.environments else defaults + current.environments
        return definitions.flatMap { env -> env.urls.map { it.configKey } + env.requiredKeys }.toSet()
    }

    /** 只导出已提交内容，不含 revision、内部默认基线和鉴权状态。 */
    fun exportConfiguration(environmentIds: Set<String>): String =
        ConfigurationTransferCodec.export(snapshot(), environmentIds.toSet())

    /** 读取可选环境清单；不采用文件中的默认环境，不创建草稿或持久化。 */
    fun inspectImport(json: String): ImportInspectionResult {
        if (isReadOnly) return ImportInspectionResult.Failure(ImportFailureReason.READ_ONLY, "Fixed environment is read-only")
        return try {
            val environments = ConfigurationTransferCodec.parse(json, knownBusinessKeys())
            policy.validate(environments)
            ImportInspectionResult.Success(environments.map { ImportEnvironmentInfo(it.id, it.name, it.urls.size) })
        } catch (error: ImportException) {
            ImportInspectionResult.Failure(error.reason, error.message.orEmpty())
        } catch (error: IllegalArgumentException) {
            ImportInspectionResult.Failure(ImportFailureReason.VALIDATION, error.message ?: "Invalid configuration")
        } catch (_: Exception) {
            ImportInspectionResult.Failure(ImportFailureReason.VALIDATION, "Invalid configuration")
        }
    }

    /** 以本机草稿为基础生成导入预览；调用方确认后仍需 saveAsync，且不能丢弃 revision。 */
    @Synchronized
    fun previewImport(
        json: String,
        baseDraft: UrlSnapshot,
        environmentIds: Set<String>,
        mode: ImportMode
    ): ImportResult {
        if (isReadOnly) return ImportResult.Failure(ImportFailureReason.READ_ONLY, "Fixed environment is read-only")
        if (baseDraft.revision != state.revision) {
            return ImportResult.Failure(ImportFailureReason.CONFLICT, "Configuration changed; preview again")
        }
        return try {
            val knownKeys = knownBusinessKeys()
            val base = copy(baseDraft).let { snapshot ->
                snapshot.copy(environments = snapshot.environments.map { UrlRules.validate(it, checkRequired = false) })
            }
            require(base.environments.isNotEmpty() && base.environments.map { it.id }.distinct().size == base.environments.size) {
                "Invalid draft environments"
            }
            require(base.environments.any { it.id == base.environmentId }) { "Unknown current draft environment" }
            base.environments.forEachIndexed { index, environment ->
                if ((environment.urls.map { it.configKey } + environment.requiredKeys).any { it !in knownKeys }) {
                    throw ImportException(ImportFailureReason.UNKNOWN_BUSINESS, "draft.environments[$index]: undeclared business key")
                }
                val declaration = defaults.find { it.id == environment.id } ?: state.environments.find { it.id == environment.id }
                require(declaration == null || environment.requiredKeys == declaration.requiredKeys) { "Required key declarations cannot be changed" }
            }
            val imported = ConfigurationTransferCodec.parse(json, knownKeys)
            policy.validate(imported)
            require((defaults + state.environments).none { declaration ->
                declaration.id in environmentIds && base.environments.none { it.id == declaration.id }
            }) { "Existing import environment is missing from draft" }
            val declaredGroups = (defaults + state.environments).groupBy { it.id }.mapValues { (_, environments) ->
                environments.flatMap { it.urls.map { value -> value.configKey } + it.requiredKeys }.toSet()
            }
            val (draft, changes) = ConfigurationTransferCodec.preview(base, imported, environmentIds.toSet(), mode, declaredGroups)
            ImportResult.Ready(copy(draft), changes)
        } catch (error: ImportException) {
            ImportResult.Failure(error.reason, error.message.orEmpty())
        } catch (error: IllegalArgumentException) {
            ImportResult.Failure(ImportFailureReason.VALIDATION, error.message ?: "Invalid configuration")
        } catch (_: Exception) {
            ImportResult.Failure(ImportFailureReason.VALIDATION, "Invalid configuration")
        }
    }

    /** 获取内置默认值副本；未知环境抛出 NoSuchElementException。 */
    fun defaultEnvironment(id: String): UrlEnvironment = defaults.first {
        it.id == id && (!isReadOnly || it.id == fixedEnvironmentId)
    }.let {
        it.copy(urls = it.urls.map { url -> url.copy() }, requiredKeys = it.requiredKeys.toSet())
    }

    fun getUrl(configKey: String): String? = getBaseUrl(configKey)?.url

    override fun getBaseUrl(configKey: String, defaultUrl: String?): BaseUrl? {
        val selected = state.urls.find { it.configKey == configKey && it.select }?.copy()
        if (selected != null || defaultUrl == null) return selected
        require(!isReadOnly) { "Fallback is unavailable in fixed environment mode" }
        return UrlRules.normalize(BaseUrl(configKey, defaultUrl, true))
    }

    /** 仅环境或生效地址变化才通知；宿主应在相应生命周期结束时移除监听器。 */
    fun addListener(listener: UrlChangeListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: UrlChangeListener) {
        listeners.remove(listener)
    }

    /** 校验和提交整份快照；验证失败、存储失败或 revision 过期均不覆盖当前内存状态。 */
    @Synchronized
    fun save(candidate: UrlSnapshot): SaveResult {
        if (storageUncertain) {
            return SaveResult.Failure(SaveResult.Reason.STORAGE, "Reload storage before retrying")
        }
        if (candidate.revision != state.revision) {
            return SaveResult.Failure(SaveResult.Reason.CONFLICT, "Configuration changed; reload before saving")
        }
        val validated = try {
            require(candidate.environments.all { env ->
                val definition = defaults.find { it.id == env.id }
                definition == null || env.requiredKeys == definition.requiredKeys
            }) { "Required key declarations cannot be changed" }
            require(candidate.environments.map { it.id }.distinct().size == candidate.environments.size) {
                "Duplicate environment"
            }
            candidate.copy(environments = candidate.environments.map {
                UrlRules.validate(it, checkRequired = it.id == candidate.environmentId)
            }).also {
                policy.validate(it.environments)
                require(it.environments.any { env -> env.id == it.environmentId }) { "Unknown environment" }
            }
        } catch (e: Exception) {
            return SaveResult.Failure(SaveResult.Reason.VALIDATION, e.message ?: "Invalid configuration")
        }
        return commit(validated)
    }

    private fun commit(validated: UrlSnapshot): SaveResult {
        if (isReadOnly) {
            return if (validated == state) SaveResult.Success(snapshot(), false)
            else SaveResult.Failure(SaveResult.Reason.VALIDATION, "Fixed environment is read-only")
        }
        if (storageUncertain) {
            return SaveResult.Failure(SaveResult.Reason.STORAGE, "Reload storage before retrying")
        }
        val previous = state
        if (validated == previous) return SaveResult.Success(snapshot(), false)
        if (previous.revision == Long.MAX_VALUE) return SaveResult.Failure(SaveResult.Reason.VALIDATION, "Revision exhausted")
        val next = copy(validated.copy(revision = previous.revision + 1))
        // 在写盘前完成只读视图构建。这里若失败，磁盘和读者仍共同指向旧版本。
        val prepared = Published(next)
        try {
            store.write(next)
        } catch (_: Exception) {
            // 写入可能已完成而校验失败，必须重新读取确认，不能盲目重试覆盖磁盘。
            storageUncertain = true
            return SaveResult.Failure(
                SaveResult.Reason.STORAGE,
                "Unable to persist configuration; reload before retrying"
            )
        }
        publish(prepared)
        notifyChanged(previous, next)
        return SaveResult.Success(snapshot(), true)
    }

    private fun notifyChanged(previous: UrlSnapshot, next: UrlSnapshot) {
        if (previous.environmentId == next.environmentId && previous.effectiveUrls() == next.effectiveUrls()) return
        val observers = listeners.toList()
        dispatch {
            observers.forEach { observer ->
                try {
                    observer.onChanged(copy(previous), copy(next))
                } catch (e: Exception) {
                    Log.e("MultiUrlManager", "Configuration listener failed", e)
                }
            }
        }
    }

    /** 入队前复制草稿，防止调用方后续修改；后台串行写入，结果回到主线程。 */
    fun saveAsync(candidate: UrlSnapshot, callback: (SaveResult) -> Unit) {
        val input = copy(candidate)
        executor.execute {
            val result = save(input)
            dispatch { callback(result) }
        }
    }

    internal fun reloadAsync(callback: (Result<UrlSnapshot>) -> Unit) = reloadForEditor(callback)

    fun reloadForEditor(callback: (Result<UrlSnapshot>) -> Unit) {
        executor.execute {
            val result = runCatching {
                refreshData()
                snapshot()
            }
            dispatch { callback(result) }
        }
    }

    @Synchronized
    fun switchEnvironment(id: String): SaveResult = save(snapshot().copy(environmentId = id))

    @Synchronized
    fun restoreDefaults(): SaveResult {
        val environment = defaults.find { it.id == state.environmentId }
            ?: return SaveResult.Failure(SaveResult.Reason.VALIDATION, "No defaults for current environment")
        return replace(environment.urls)
    }

    @Synchronized
    fun select(configKey: String, url: String): SaveResult = try {
        val normalized = UrlRules.normalize(BaseUrl(configKey, url, true))
        val existing = state.urls.find { it.configKey == normalized.configKey && it.url == normalized.url }
        replace(UrlRules.upsert(state.urls, existing?.copy(select = true) ?: normalized))
    } catch (_: Exception) {
        SaveResult.Failure(SaveResult.Reason.VALIDATION, "Invalid key or HTTP(S) base URL")
    }

    private fun replace(urls: List<BaseUrl>): SaveResult {
        val current = snapshot()
        return save(current.copy(environments = current.environments.map {
            if (it.id == current.environmentId) it.copy(urls = urls) else it
        }))
    }

    @Synchronized
    override fun addBaseURL(baseUrl: BaseUrl) {
        checkResult(replace(UrlRules.upsert(state.urls, baseUrl)))
    }

    @Synchronized
    override fun addBaseURL(baseUrls: Collection<BaseUrl>) {
        val inputs = baseUrls.map { it.copy() }
        UrlRules.validate(UrlEnvironment("input", "input", inputs))
        checkResult(replace(inputs.fold(state.urls) { values, value -> UrlRules.upsert(values, value) }))
    }

    @Synchronized
    override fun updateBaseURL(baseUrls: Collection<BaseUrl>) {
        checkResult(replace(baseUrls.map { it.copy() }))
    }

    @Synchronized
    override fun remove(baseUrl: BaseUrl) {
        checkResult(replace(state.urls.filterNot { it.configKey == baseUrl.configKey && it.url == baseUrl.url }))
    }

    @Synchronized
    override fun clear() {
        // 兼容旧清空入口；保留环境与必选声明，之后普通保存仍须补齐当前环境必选项。
        checkResult(commit(snapshot().copy(environments = state.environments.map { it.copy(urls = emptyList()) })))
    }

    @Synchronized
    override fun refreshData() {
        if (isReadOnly) return
        val loaded = try {
            store.read() ?: throw IllegalStateException("No persisted state; cannot reload")
        } catch (error: Exception) {
            // 读取可能包含默认定义升级写入；失败后必须先确认磁盘，不能继续覆盖不确定结果。
            storageUncertain = true
            throw error
        }
        val previous = state
        publish(Published(copy(loaded)))
        storageUncertain = false
        notifyChanged(previous, state)
    }

    companion object {
        @Volatile
        var instance: BaseUrlManager? = null
            private set

        @JvmStatic
        fun builder(context: Context): Builder = Builder(context.applicationContext)

        private fun copy(value: UrlSnapshot): UrlSnapshot = value.copy(environments = value.environments.map {
            it.copy(urls = it.urls.map { url -> url.copy() }, requiredKeys = it.requiredKeys.toSet())
        })

        private fun sameDefinitions(first: List<UrlEnvironment>, second: List<UrlEnvironment>): Boolean =
            first.map { it.copy(urls = it.urls.map { url -> url.copy(time = 0) }) } ==
                second.map { it.copy(urls = it.urls.map { url -> url.copy(time = 0) }) }

        private fun checkResult(result: SaveResult) {
            if (result is SaveResult.Failure) throw IllegalStateException("${result.reason}: ${result.message}")
        }

        /** 默认来源依次为显式环境、Provider、assets；默认环境优先级为 Builder、JSON、旧 release_defaults。 */
        class Builder(private val context: Context) {
            internal var policy = UrlPolicy()
            internal var strictProduction = false
            internal var fixedTargets: Map<String, String>? = null
            private var provider: (() -> List<BaseUrl>)? = null
            private var environments: List<UrlEnvironment>? = null
            private var environmentId: String? = null
            private var fixedEnvironmentId: String? = null
            private var businessNames: Map<String, String>? = null

            fun setDefaultProvider(provider: (() -> List<BaseUrl>)?): Builder = apply { this.provider = provider }

            fun setFileConfigKey(key: String): Builder = setDefaultEnvironment(key)

            fun setDefaultEnvironment(id: String): Builder = apply { environmentId = id }

            fun setEnvironments(values: List<UrlEnvironment>): Builder = apply { environments = values }

            /** 仅使用指定的内置环境；不会迁移、删除或覆盖普通模式的设备数据。 */
            fun setFixedEnvironment(id: String): Builder = apply {
                require(id.isNotBlank()) { "Fixed environment id must not be blank" }
                fixedEnvironmentId = id
            }

            /** 覆盖 JSON 展示名；复制输入，避免初始化后被调用方改写。 */
            fun setBusinessNames(values: Map<String, String>): Builder = apply {
                require(values.all { (key, name) -> key.isNotBlank() && name.isNotBlank() }) {
                    "Business names must not be blank"
                }
                businessNames = values.toMap()
            }

            fun build(): BaseUrlManager = synchronized(BaseUrlManager::class.java) {
                val fileConfig = if (environments == null && provider == null) {
                    BaseUrlConfigLoader.loadConfiguration(context)
                } else {
                    null
                }
                val defaultId = fixedEnvironmentId ?: environmentId ?: fileConfig?.defaultEnvironment
                    ?: BaseUrlConfigLoader.RELEASE_CONFIG_KEY
                val definitions = (environments
                    ?: provider?.let { listOf(UrlEnvironment(defaultId, defaultId, it())) }
                    ?: requireNotNull(fileConfig).environments).map { UrlRules.validate(it) }
                require(definitions.isNotEmpty() && definitions.map { it.id }.distinct().size == definitions.size) {
                    "Invalid environments"
                }
                require(definitions.any { it.id == defaultId }) { "Unknown default environment" }
                // 在复用旧实例、创建固定实例及任何设备存储访问之前完成检查。
                // 不能先发布 Ready 再由业务层核对，否则早到的请求可能已经拿到错误目标。
                if (strictProduction || fixedTargets != null) {
                    val declared = if (fileConfig != null) fileConfig.defaultEnvironment else environmentId ?: defaultId
                    validateFixedTargets(requireNotNull(fixedEnvironmentId), declared, definitions, fixedTargets)
                }
                val names = businessNames ?: fileConfig?.businessNames.orEmpty()
                val knownKeys = definitions.flatMap { env -> env.urls.map { it.configKey } + env.requiredKeys }.toSet()
                require(names.keys.all { it in knownKeys }) { "Business name references an unknown key" }
                policy.validate(if (fixedEnvironmentId == null) definitions else definitions.filter { it.id == defaultId })
                instance?.let { existing ->
                    require(sameDefinitions(existing.defaults, definitions) && existing.defaultId == defaultId &&
                        existing.fixedEnvironmentId == fixedEnvironmentId && existing.businessNames == names && existing.policy == policy) {
                        "BaseUrlManager already initialized with different configuration"
                    }
                    return@synchronized existing
                }
                if (fixedEnvironmentId != null) {
                    val definition = definitions.single { it.id == fixedEnvironmentId }
                    // revision 0 仅标识本次只读定义，与设备文件的修订号无关。
                    val initial = UrlSnapshot(0, definition.id, listOf(definition))
                    val unusedStore = object : StateStore {
                        override fun read(): UrlSnapshot? = error("Fixed environment cannot read storage")
                        override fun write(state: UrlSnapshot) = error("Fixed environment cannot write storage")
                    }
                    return@synchronized BaseUrlManager(definitions, initial, unusedStore).also {
                        it.defaultId = defaultId
                        it.fixedEnvironmentId = fixedEnvironmentId
                        it.businessNames = names.toMap()
                        it.policy = policy
                        instance = it
                    }
                }
                val store = FileStateStore(context, definitions, policy)
                // 已存配置和迁移优先；构建变体只决定首次安装默认值，不强制覆盖用户选择。
                val persisted = store.read() ?: store.migrate(definitions)
                val initial = persisted ?: UrlSnapshot(0, defaultId, definitions).also(store::write)
                BaseUrlManager(definitions, initial, store).also {
                    it.defaultId = defaultId
                    it.businessNames = names.toMap()
                    it.policy = policy
                    instance = it
                }
            }
        }
    }
}
