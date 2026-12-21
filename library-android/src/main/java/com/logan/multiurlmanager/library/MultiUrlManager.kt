package com.logan.multiurlmanager.library

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.Closeable
import java.io.IOException

/** 订阅由调用方持有。页面离开或对象销毁时调用 [close]，停止接收后续通知。 */
fun interface Subscription : Closeable {
    override fun close()
}

fun interface UpdateCallback {
    fun complete(result: UpdateResult)
}

/** 每个进程一个安装实例。启动任务由应用持有，取消等待不会中断迁移。 */
class MultiUrlManager internal constructor(
    private val definition: Definition,
    load: () -> BaseUrlManager
) : UrlResolver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val status = MutableStateFlow<Initialization>(Initialization.Initializing)
    /** 安装后即可观察。只有 [Initialization.Ready] 才能同步查询地址或创建草稿。 */
    val initialization = status.asStateFlow()
    @Volatile private var engine: BaseUrlManager? = null

    init {
        scope.launch {
            try {
                // Ready 是同步查询的入口。必须先发布完整引擎，再唤醒 awaitReady 和主线程回调。
                // 失败也结束等待，同一进程再次 install 相同配置只会取回当前实例。
                engine = load()
                status.value = Initialization.Ready
            } catch (e: Exception) {
                val code = if (e is IOException) ErrorCode.STORAGE_FAILURE else ErrorCode.INVALID_CONFIGURATION
                status.value = Initialization.Failed(UrlError(code, e.message ?: "Cannot load configuration"))
            }
        }
    }

    private fun ready(): BaseUrlManager = when (val state = status.value) {
        is Initialization.Failed -> throw UrlException(state.error)
        Initialization.Initializing -> throw UrlException(UrlError(ErrorCode.NOT_READY, "Call awaitReady() first"))
        Initialization.Ready -> checkNotNull(engine)
    }

    /**
     * 挂起到初始化结束，成功返回同一实例。取消当前协程的等待不会取消进程内的加载任务。
     * @throws UrlException 加载失败时携带初始化错误。
     */
    suspend fun awaitReady(): MultiUrlManager {
        initialization.first { it !is Initialization.Initializing }
        ready()
        return this
    }

    /** 在主线程回调一次就绪或失败状态。主线程调用且已加载时，回调可能在本方法返回前执行。 */
    fun whenReady(callback: ReadyCallback): Subscription {
        val job = scope.launch(Dispatchers.Main.immediate) {
            callback.complete(initialization.first { it !is Initialization.Initializing })
        }
        return Subscription { job.cancel() }
    }

    fun interface ReadyCallback { fun complete(state: Initialization) }
    fun interface Listener { fun changed(state: ActiveState) }
    fun interface EditAction { fun apply(editor: UrlEditor) }

    /**
     * 读取同一次提交的环境、版本和所有已选地址。单次请求应保留这份表，
     * 避免切换恰好发生在两次独立查询之间。未就绪或加载失败时抛出 [UrlException]。
     */
    override fun routingTable() = ready().routingTable()
    /** 只关注环境 ID 和已选地址。修改备注或添加未选候选不会触发更新。 */
    val activeState get() = ready().activeState
    /** 包含所有环境、候选和备注的最新已提交快照。连续提交时，慢收集者可能跳过中间状态。 */
    val configurationState get() = ready().configurationState
    val currentEnvironment get() = configurationState.value.current
    val isReadOnly get() = ready().isReadOnly
    /** 返回当前路由表的只读地址映射。保存后需要重新读取或订阅 [activeState]。 */
    fun activeUrls() = routingTable().targets
    /** 查询当前环境中已选地址。业务不存在或尚未选择时均返回 null。 */
    fun url(key: String) = activeUrls()[key]
    fun url(key: ServiceKey) = url(key.value)
    /** 业务不存在或尚未选择时抛出 [UrlException]，可根据错误码区分两种情况。 */
    fun requireUrl(key: String) = url(key) ?: throw UrlException(UrlError(
        if (key in ready().knownBusinessKeys()) ErrorCode.UNKNOWN_CANDIDATE else ErrorCode.UNKNOWN_SERVICE,
        "No selected URL", key = key))
    fun requireUrl(key: ServiceKey) = requireUrl(key.value)
    fun environments() = configurationState.value.environments
    fun candidates(key: String) = currentEnvironment.services[key]?.candidates.orEmpty()
    fun candidates(key: ServiceKey) = candidates(key.value)
    fun endpoint(key: String) = currentEnvironment.services[key]?.let { group ->
        group.candidates.firstOrNull { it.url == group.selectedUrl }
    }
    /** 只在该业务的地址值变化时发出更新。需要区分同地址的不同环境时收集 [activeState]。 */
    fun observeUrl(key: String) = activeState.map { it.urls[key] }.distinctUntilChanged()
    /** 在主线程接收当前及后续生效状态。调用方负责关闭返回的订阅。 */
    fun subscribe(listener: Listener): Subscription {
        val states = activeState
        val job = scope.launch(Dispatchers.Main.immediate) { states.collect { listener.changed(it) } }
        return Subscription { job.cancel() }
    }

    /** 可在初始化期间读取。missing 包含所有当前未选址的已知业务，包括可选业务。 */
    fun diagnose(): DiagnosticReport {
        val state = status.value
        val loaded = engine?.takeIf { state == Initialization.Ready }
        val snapshot = loaded?.configurationState?.value
        val missing = loaded?.knownBusinessKeys().orEmpty() - snapshot?.routing?.targets?.keys.orEmpty()
        return DiagnosticReport(state, snapshot?.activeEnvironmentId, snapshot?.revision,
            definition.fixed != null, loaded?.uncertain == true, missing.frozen())
    }

    /** 同步检查文件内容并列出环境，不修改草稿。文件读取和解析应放在后台线程。 */
    fun inspectImport(json: String) = ready().inspectImport(json)
    /** 同步导出已提交的指定环境，不包含管理页中尚未保存的修改。 */
    fun exportConfiguration(ids: Set<String>) = ready().exportConfiguration(ids)
    /** 从最新提交创建独立草稿。同时打开的草稿若先后保存，后者可能遇到 [ErrorCode.CONFLICT]。 */
    fun beginEdit() = ready().beginEdit()
    /**
     * 在调用方协程中编辑，提交时切到 IO 线程。返回结果应区分无变化、已保存与失败。
     * 框架校验错误由提交结果返回，调用方在 [block] 中主动抛出的异常会向外传播。
     */
    suspend fun edit(block: UrlEditor.() -> Unit): UpdateResult {
        val editor = try { beginEdit() } catch (e: UrlException) { return UpdateResult.Failure(e.error) }
        editor.block()
        return editor.commit()
    }

    /** 重新读取持久化状态。写入结果不确定时先成功重载，再根据最新状态决定是否重做修改。 */
    suspend fun reload(): UpdateResult = withContext(Dispatchers.IO) {
        val store = try { ready() } catch (e: UrlException) { return@withContext UpdateResult.Failure(e.error) }
        // 与 save 共用引擎锁，防止另一笔提交插入两次快照读取之间，混入本次重载的差异。
        synchronized(store) {
            val before = store.snapshot()
            try {
                store.refreshData()
                val after = store.snapshot()
                UpdateResult.Success(ConfigurationSnapshot(after), before != after, UrlEditor.changes(before, after))
            } catch (_: Exception) {
                UpdateResult.Failure(UrlError(ErrorCode.STORAGE_FAILURE, "Reload failed"))
            }
        }
    }

    /** 激活已有环境并持久化。若还需修改目标环境的选址，用 [edit] 一次提交，避免短暂使用旧选址。 */
    suspend fun switchEnvironment(id: String) = edit { switchEnvironment(id) }
    /** 只选择已存在的候选。希望同时添加新地址时使用 [addAndSelect]。 */
    suspend fun select(key: String, url: String) = edit { select(key, url) }
    suspend fun select(key: ServiceKey, url: String) = select(key.value, url)
    /** 仅添加，保留当前选择。已存在的候选不会被覆盖。 */
    suspend fun addCandidate(key: String, url: String, remark: String? = null) = edit { addCandidate(key, url, remark) }
    suspend fun addAndSelect(key: String, url: String, remark: String? = null) = edit { addAndSelect(key, url, remark) }
    /** 删除已选项不会自动启用备用地址。必选业务应在同一份 [edit] 中指定替代项。 */
    suspend fun removeCandidate(key: String, url: String) = edit { removeCandidate(key, url) }
    /** 只替换当前内置环境中该业务的候选与选中状态，其余业务保持原样。 */
    suspend fun restoreService(key: String) = edit { restoreService(key) }
    /** 恢复当前环境的打包地址。自定义环境没有可恢复的默认定义。 */
    suspend fun restoreEnvironment() = edit { restoreEnvironment() }
    /** 恢复打包默认值和初始环境，会丢弃自定义环境及本地修改。调用前应向用户确认。 */
    suspend fun restoreAll() = edit { restoreAll() }

    /** 供 Java 调用。编辑操作在 IO 线程执行，正常返回的提交结果在主线程回调。 */
    fun editAsync(action: EditAction, callback: UpdateCallback) {
        scope.launch {
            val result = edit { action.apply(this) }
            withContext(Dispatchers.Main) { callback.complete(result) }
        }
    }
    fun switchEnvironmentAsync(id: String, callback: UpdateCallback) =
        editAsync({ it.switchEnvironment(id) }, callback)

    companion object {
        @Volatile private var instance: MultiUrlManager? = null
        /** 取得本进程的安装实例。未安装时抛出 IllegalStateException，已安装仍需等待就绪。 */
        @JvmStatic fun get() = checkNotNull(instance) { "Call MultiUrlManager.install first" }
        /** 默认从 assets/base_urls_config.json 加载唯一的 production 环境，禁止切换和读写设备配置。 */
        @JvmStatic fun install(context: Context) = install(context, UrlConfiguration())
        @JvmStatic fun install(context: Context, block: UrlConfiguration.() -> Unit) =
            install(context, UrlConfiguration().apply(block))

        /**
         * 开发包传 true，允许切换并保存选择。传 false 时仅接受唯一的 production 环境，
         * 每个业务须为必选且只有一个已选 HTTPS 地址，不读取设备配置。
         * 未声明代码环境时加载宿主 assets。域名归属需由宿主在构建时或通过独立审核表确认。
         */
        @JvmStatic @JvmOverloads
        fun install(context: Context, allowSwitching: Boolean, block: UrlConfiguration.() -> Unit = {}): MultiUrlManager {
            return install(context, UrlConfiguration().apply(block), allowSwitching)
        }

        /**
         * 默认使用严格生产模式。若已显式指定 fixedEnvironment，则按该只读策略加载。
         * 相同策略和定义会复用已有实例。切换环境请用 [switchEnvironment]。
         */
        @JvmStatic fun install(context: Context, configuration: UrlConfiguration): MultiUrlManager =
            installDefinition(context, configuration.definition(), null)

        /** Java 和预先构造配置的宿主也可显式启用调试切换。固定环境始终只读。 */
        @JvmStatic fun install(context: Context, configuration: UrlConfiguration, allowSwitching: Boolean): MultiUrlManager =
            installDefinition(context, configuration.definition(), allowSwitching)

        @Synchronized private fun installDefinition(context: Context, definition: Definition, allowSwitching: Boolean?): MultiUrlManager {
            // 仅变换本次安装的快照，不修改调用方持有的配置。省略开关时保留显式固定环境的语义。
            val lockProduction = allowSwitching == false || (allowSwitching == null && definition.fixed == null)
            val spec = if (lockProduction) {
                require(definition.fixed == null || definition.fixed == "production") { "Conflicting fixed environment" }
                require(definition.default == null || definition.default == "production") { "Conflicting default environment" }
                definition.copy(fixed = "production", strictProduction = true)
            } else definition
            val app = context.applicationContext
            instance?.let {
                require(it.definition == spec) { "Already installed with different configuration" }
                return it
            }
            return MultiUrlManager(spec) {
                BaseUrlManager.builder(app).apply {
                    spec.default?.let(::setDefaultEnvironment)
                    spec.fixed?.let(::setFixedEnvironment)
                    fixedTargets = spec.fixedTargets
                    strictProduction = spec.strictProduction
                    if (spec.names.isNotEmpty()) setBusinessNames(spec.names)
                    if (spec.environments.isNotEmpty()) setEnvironments(spec.environments)
                    policy = spec.policy
                }.build()
            }.also { instance = it }
        }
    }
}
