package com.logan.multiurlmanager.library

import com.logan.multiurlmanager.library.bean.BaseUrl
import com.logan.multiurlmanager.library.internal.UrlRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 草稿只归创建方使用。commit 在切换线程前固定输入，不把可变对象交给调用方。 */
class UrlEditor internal constructor(private val engine: BaseUrlManager, private val base: UrlSnapshot) {
    private var draft = base
    private val keys = engine.knownBusinessKeys()
    private var failure: UrlError? = null
    /** 当前工作副本，可包含尚未补齐必选项的中间状态。读取它不会触发校验或提交。 */
    val configuration get() = ConfigurationSnapshot(draft)

    private fun fail(code: ErrorCode, message: String, key: String? = null): Nothing =
        throw UrlException(UrlError(code, message, draft.environmentId, key))

    /** 保留第一个错误并停止后续操作，避免批量编辑中只有部分修改被保存。 */
    private inline fun operation(key: String? = null, action: () -> Unit) {
        if (failure != null) return
        try {
            if (engine.isReadOnly) fail(ErrorCode.READ_ONLY, "Fixed environment")
            if (key != null && key !in keys) fail(ErrorCode.UNKNOWN_SERVICE, "Unknown service", key)
            action()
        } catch (e: UrlException) {
            failure = e.error
        } catch (e: IllegalArgumentException) {
            failure = UrlError(ErrorCode.INVALID_CONFIGURATION, e.message.orEmpty(), draft.environmentId, key)
        }
    }

    private fun normalized(key: String, url: String): String = try {
        UrlRules.normalize(BaseUrl(key, url)).url.also(engine.policy::check)
    } catch (_: Exception) {
        fail(ErrorCode.INVALID_URL, "Invalid or disallowed Base URL", key)
    }

    private fun replace(items: List<BaseUrl>) {
        draft = draft.copy(environments = draft.environments.map {
            if (it.id == draft.environmentId) it.copy(urls = items) else it
        })
    }

    /** 只改变草稿的当前环境，后续针对业务的操作将应用到该环境。 */
    fun switchEnvironment(id: String) = operation {
        if (draft.environments.none { it.id == id }) fail(ErrorCode.UNKNOWN_ENVIRONMENT, "Unknown environment: $id")
        draft = draft.copy(environmentId = id)
    }

    /** 按业务键和规范化地址匹配候选。不会创建候选，也不会清除其他业务的选择。 */
    fun select(key: String, url: String) = operation(key) {
        val target = normalized(key, url)
        val existing = draft.urls.find { it.configKey == key && it.url == target }
            ?: fail(ErrorCode.UNKNOWN_CANDIDATE, "Unknown candidate", key)
        replace(UrlRules.upsert(draft.urls, existing.copy(select = true)))
    }

    /** 只新增未选项。地址规范化后与同组候选重复会使整份草稿失败。 */
    @JvmOverloads fun addCandidate(key: String, url: String, remark: String? = null) = operation(key) {
        val target = normalized(key, url)
        require(draft.urls.none { it.configKey == key && it.url == target }) { "Duplicate candidate" }
        replace(draft.urls + BaseUrl(key, target, false, remark))
    }

    /** 选中指定地址，不存在时新增。已有候选在未提供备注时保留原备注。 */
    @JvmOverloads fun addAndSelect(key: String, url: String, remark: String? = null) = operation(key) {
        val target = normalized(key, url)
        val old = draft.urls.find { it.configKey == key && it.url == target }
        replace(UrlRules.upsert(draft.urls, BaseUrl(key, target, true, remark ?: old?.remark)))
    }

    /** 删除后允许暂时缺少必选项，便于在同一草稿中先删旧地址、再选新地址。 */
    fun removeCandidate(key: String, url: String) = operation(key) {
        val target = normalized(key, url)
        val remaining = draft.urls.filterNot { it.configKey == key && it.url == target }
        if (remaining.size == draft.urls.size) fail(ErrorCode.UNKNOWN_CANDIDATE, "Unknown candidate", key)
        replace(remaining)
    }

    private fun defaults() = try { engine.defaultEnvironment(draft.environmentId) }
        catch (_: NoSuchElementException) { fail(ErrorCode.UNKNOWN_ENVIRONMENT, "No packaged defaults") }

    fun restoreService(key: String) = operation(key) {
        val items = defaults().urls.filter { it.configKey == key }
        val kept = draft.urls.filterNot { it.configKey == key }.toMutableList()
        val index = draft.urls.indexOfFirst { it.configKey == key }
        kept.addAll(if (index < 0) kept.size else index, items)
        replace(kept)
    }

    fun restoreEnvironment() = operation { replace(defaults().urls) }
    /** 重置整份草稿，包括当前环境和自定义环境。仍保留创建草稿时的版本以检查冲突。 */
    fun restoreAll() = operation { draft = engine.defaultsSnapshot(base.revision) }

    /** 创建自定义环境。省略来源时为空环境，创建后需显式调用 [switchEnvironment] 才会切换。 */
    @JvmOverloads fun createEnvironment(id: String, name: String, copyFrom: String? = null) = operation {
        require(id.isNotBlank() && name.isNotBlank() && draft.environments.none { it.id == id }) { "Invalid or duplicate environment" }
        val env = if (copyFrom == null) UrlEnvironment(id, name, emptyList())
        else draft.environments.find { it.id == copyFrom }?.copy(id = id, name = name)
            ?: fail(ErrorCode.UNKNOWN_ENVIRONMENT, "Missing source environment")
        draft = draft.copy(environments = draft.environments + env)
    }

    private fun custom(id: String) {
        if (draft.environments.none { it.id == id }) fail(ErrorCode.UNKNOWN_ENVIRONMENT, "Unknown environment")
        require(engine.defaultsSnapshot(base.revision).environments.none { it.id == id }) { "Built-in environment" }
    }

    fun renameEnvironment(id: String, name: String) = operation {
        custom(id)
        require(name.isNotBlank())
        draft = draft.copy(environments = draft.environments.map { if (it.id == id) it.copy(name = name) else it })
    }

    fun deleteEnvironment(id: String) = operation {
        custom(id)
        require(id != draft.environmentId) { "Switch environment before deleting" }
        draft = draft.copy(environments = draft.environments.filterNot { it.id == id })
    }

    /** 将选定环境合入现有草稿，保留导入前的编辑上下文。预览与提交都可能遇到版本冲突。 */
    fun importConfiguration(json: String, ids: Set<String>, mode: ImportMode) = operation {
        when (val result = engine.previewImport(json, draft, ids, mode)) {
            is ImportResult.Ready -> draft = result.draft
            is ImportResult.Failure -> fail(when (result.reason) {
                ImportFailureReason.CONFLICT -> ErrorCode.CONFLICT
                ImportFailureReason.UNKNOWN_BUSINESS -> ErrorCode.UNKNOWN_SERVICE
                else -> ErrorCode.INVALID_CONFIGURATION
            }, result.message)
        }
    }

    /**
     * 对比创建草稿时的配置与当前草稿。已有操作失败时抛出 [UrlException]。
     * 预览不写盘，也不预留版本，最终的必选项与并发检查在 [commit] 时执行。
     */
    fun preview(): List<Change> {
        failure?.let { throw UrlException(it) }
        return changes(base, draft)
    }

    /** 为旧版页面和兼容接口提供独立副本。新代码可以读取 [configuration]。 */
    fun snapshot(): UrlSnapshot {
        failure?.let { throw UrlException(it) }
        return draft.copy(environments = draft.environments.map { env ->
            env.copy(urls = env.urls.map { it.copy() }, requiredKeys = env.requiredKeys.toSet())
        })
    }

    /** 提交整份草稿。遇到版本冲突时，从管理器重新创建草稿并核对差异，避免覆盖其他编辑。 */
    suspend fun commit(): UpdateResult {
        failure?.let { return UpdateResult.Failure(it) }
        val input = draft
        val env = input.environments.single { it.id == input.environmentId }
        env.requiredKeys.firstOrNull { key -> env.urls.none { it.configKey == key && it.select } }?.let {
            return UpdateResult.Failure(UrlError(ErrorCode.REQUIRED_SERVICE_MISSING, "Missing required selection", env.id, it))
        }
        return withContext(Dispatchers.IO) {
            val blocked = engine.uncertain
            when (val result = engine.save(input)) {
                is SaveResult.Success -> UpdateResult.Success(ConfigurationSnapshot(result.snapshot), result.changed, changes(base, result.snapshot))
                is SaveResult.Failure -> UpdateResult.Failure(UrlError(when {
                    engine.isReadOnly -> ErrorCode.READ_ONLY
                    result.reason == SaveResult.Reason.CONFLICT -> ErrorCode.CONFLICT
                    result.reason == SaveResult.Reason.STORAGE -> if (blocked) ErrorCode.STORAGE_UNCERTAIN else ErrorCode.STORAGE_FAILURE
                    else -> ErrorCode.INVALID_CONFIGURATION
                }, result.message))
            }
        }
    }

    companion object {
        /**
         * 按环境 ID、业务键和地址比较用户可见差异。仅时间戳或顺序变化不单列，
         * 因此差异列表只适合展示，是否实际写入以 [UpdateResult.Success.changed] 为准。
         */
        @JvmStatic fun changes(before: UrlSnapshot, after: UrlSnapshot): List<Change> = buildList {
            if (before.environmentId != after.environmentId) add(Change(after.environmentId, null,
                Change.Kind.SWITCH, before.environmentId, after.environmentId))
            val old = before.environments.associateBy { it.id }
            val new = after.environments.associateBy { it.id }
            for (id in old.keys + new.keys) {
                val a = old[id]
                val b = new[id]
                if (a?.name != b?.name) add(Change(id, null, Change.Kind.ENVIRONMENT, a?.name, b?.name))
                val left = a?.urls.orEmpty().groupBy { it.configKey }
                val right = b?.urls.orEmpty().groupBy { it.configKey }
                for (key in left.keys + right.keys) {
                    val x = left[key].orEmpty().associateBy { it.url }
                    val y = right[key].orEmpty().associateBy { it.url }
                    val from = x.values.find { it.select }?.url
                    val to = y.values.find { it.select }?.url
                    if (from != to) add(Change(id, key, Change.Kind.SELECTION, from, to))
                    for (url in y.keys + x.keys) when {
                        url !in x -> add(Change(id, key, Change.Kind.ADDED, null, url))
                        url !in y -> add(Change(id, key, Change.Kind.REMOVED, url, null))
                        x[url]?.remark != y[url]?.remark -> add(Change(id, key, Change.Kind.REMARK, x[url]?.remark, y[url]?.remark, url))
                    }
                }
            }
        }.frozen()
    }
}
