package com.logan.multiurlmanager.library

import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.logan.multiurlmanager.library.internal.ConfigurationTransferState
import com.logan.multiurlmanager.library.internal.ConfigurationTransferUi
import com.logan.multiurlmanager.library.internal.StateCodec
import java.util.regex.Pattern

/** 文档选择器的生命周期跟随当前窗口。IO、待展示结果和选择保存在独立的 ViewModel。 */
internal class ConfigurationTransferCoordinator(
    private val host: AppCompatActivity,
    editorProvider: () -> BaseUrlManagerActivity.EditorState,
    transferProvider: () -> ConfigurationTransferState,
    private val customRegex: () -> Pattern?,
    private val configurationError: () -> Boolean,
    private val renderUrls: () -> Unit,
    private val render: () -> Unit,
    private val businessTitle: (String) -> String,
    private val fitsImportBudget: (UrlSnapshot) -> Boolean,
    private val showError: (String) -> Unit,
    private val present: (AlertDialog, () -> Unit) -> Unit
) {
    private val editor by lazy(editorProvider)
    private val transfer by lazy(transferProvider)
    private val manager get() = BaseUrlManager.instance
    private var transferDialog: AlertDialog? = null

    private val importDocument = host.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            transfer.clear()
            showError(host.getString(R.string.base_url_transfer_cancelled))
        } else {
            val currentManager = manager
            if (currentManager == null || currentManager.isReadOnly) {
                transfer.clear()
                showError(host.getString(R.string.base_url_read_only))
            } else {
                val resolver = host.applicationContext.contentResolver
                transfer.submit(R.string.base_url_import_read_error) {
                    val json = requireNotNull(resolver.openInputStream(uri)).use(ConfigurationTransferUi::readUtf8)
                    when (val result = currentManager.inspectImport(json)) {
                        is ImportInspectionResult.Success -> ConfigurationTransferState.Outcome.Loaded(json, result.environments)
                        is ImportInspectionResult.Failure -> ConfigurationTransferState.Outcome.Notice(
                            R.string.base_url_import_invalid, result.message
                        )
                    }
                }
            }
        }
        renderUrls()
    }
    private val exportDocument = host.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val json = transfer.exportJson
        if (uri == null) {
            transfer.clear()
            showError(host.getString(R.string.base_url_transfer_cancelled))
        } else if (json == null) {
            transfer.clear()
            showError(host.getString(R.string.base_url_transfer_restart))
        } else {
            val resolver = host.applicationContext.contentResolver
            transfer.submit(R.string.base_url_export_write_error) {
                requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { it.write(json) }
                ConfigurationTransferState.Outcome.Notice(R.string.base_url_export_success)
            }
        }
        renderUrls()
    }

    fun launchImport() {
        if (editor.saving || transfer.busy || configurationError() || manager?.isReadOnly != false) return
        transfer.clear()
        transfer.stage = ConfigurationTransferState.Stage.IMPORT_PICKER
        try {
            importDocument.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        } catch (_: ActivityNotFoundException) {
            transfer.clear()
            showError(host.getString(R.string.base_url_transfer_provider_missing))
        }
        renderUrls()
    }

    fun beginExport() {
        if (editor.saving || transfer.busy || configurationError()) return
        val snapshot = manager?.snapshot() ?: return
        transfer.clear()
        transfer.environments = snapshot.environments.map { ImportEnvironmentInfo(it.id, it.name, it.urls.size) }
        transfer.selectedIds.add(snapshot.environmentId)
        transfer.stage = ConfigurationTransferState.Stage.EXPORT_SELECTION
        consumeTransfer()
    }

    fun consumeTransfer() {
        val outcome = transfer.outcome
        transfer.outcome = null
        when (outcome) {
            is ConfigurationTransferState.Outcome.Loaded -> {
                transfer.json = outcome.json
                transfer.environments = outcome.environments
                transfer.selectedIds = outcome.environments.map { it.id }.toCollection(linkedSetOf())
                transfer.mode = ImportMode.MERGE
                transfer.stage = ConfigurationTransferState.Stage.IMPORT_SELECTION
            }
            is ConfigurationTransferState.Outcome.Preview -> {
                when (val result = outcome.result) {
                    is ImportResult.Ready -> {
                        transfer.preview = result
                        transfer.previewBase = outcome.base
                        transfer.previewRevision = outcome.revision
                        transfer.stage = ConfigurationTransferState.Stage.PREVIEW
                    }
                    is ImportResult.Failure -> {
                        transfer.stage = ConfigurationTransferState.Stage.IMPORT_SELECTION
                        showError(host.getString(R.string.base_url_import_invalid) + "\n" + result.message)
                        renderUrls()
                        return
                    }
                }
            }
            is ConfigurationTransferState.Outcome.Export -> {
                transfer.exportJson = outcome.json
                transfer.stage = ConfigurationTransferState.Stage.EXPORT_PICKER
                try {
                    exportDocument.launch("multiurlmanager-configuration.json")
                } catch (_: ActivityNotFoundException) {
                    transfer.clear()
                    showError(host.getString(R.string.base_url_transfer_provider_missing))
                }
            }
            is ConfigurationTransferState.Outcome.Notice -> {
                transfer.clear()
                showError(host.getString(outcome.resource) + outcome.detail?.let { "\n$it" }.orEmpty())
            }
            null -> Unit
        }
        renderUrls()
        if (transferDialog?.isShowing == true) return
        when (transfer.stage) {
            ConfigurationTransferState.Stage.IMPORT_SELECTION -> showTransferSelection(importing = true)
            ConfigurationTransferState.Stage.EXPORT_SELECTION -> showTransferSelection(importing = false)
            ConfigurationTransferState.Stage.PREVIEW -> showImportPreview()
            else -> Unit
        }
    }

    private fun showTransferSelection(importing: Boolean) {
        val environments = transfer.environments
        val checked = environments.map { it.id in transfer.selectedIds }.toBooleanArray()
        val dialog = AlertDialog.Builder(host)
            .setTitle(if (importing) R.string.base_url_import_select else R.string.base_url_export_select)
            .setMultiChoiceItems(environments.map { "${it.name} · ${it.id} (${it.candidateCount})" }.toTypedArray(), checked) { _, index, selected ->
                if (selected) transfer.selectedIds.add(environments[index].id)
                else transfer.selectedIds.remove(environments[index].id)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> transfer.clear() }
            .setPositiveButton(if (importing) R.string.base_url_import_merge else R.string.base_url_export, null)
            .apply {
                if (importing) setNeutralButton(R.string.base_url_import_replace, null)
            }
            .create()
        dialog.setOnShowListener {
            fun proceed(mode: ImportMode) {
                if (transfer.selectedIds.isEmpty()) {
                    showError(host.getString(R.string.base_url_transfer_choose_environment))
                    return
                }
                if (importing) {
                    transfer.mode = mode
                    requestImportPreview()
                } else {
                    val currentManager = manager ?: return
                    val ids = transfer.selectedIds.toSet()
                    transfer.submit(R.string.base_url_export_write_error) {
                        ConfigurationTransferState.Outcome.Export(currentManager.exportConfiguration(ids))
                    }
                }
                dialog.dismiss()
                renderUrls()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { proceed(ImportMode.MERGE) }
            if (importing) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { proceed(ImportMode.REPLACE_ENVIRONMENTS) }
        }
        dialog.setOnCancelListener { transfer.clear() }
        transferDialog = dialog
        present(dialog) {
            // dismiss 回调可能晚于后台结果，不能清掉下一步预览或失败后待重试的输入。
            if (transferDialog === dialog) transferDialog = null
        }
        if (!importing && editor.draft?.let(StateCodec::encode) != editor.original) {
            showError(host.getString(R.string.base_url_export_committed_only))
        }
    }

    private fun requestImportPreview() {
        val currentManager = manager ?: return
        val json = transfer.json ?: return
        val draft = editor.draft ?: return
        val base = StateCodec.encode(draft)
        val revision = currentManager.snapshot().revision
        val ids = transfer.selectedIds.toSet()
        val mode = transfer.mode
        val rule = customRegex()
        val ruleError = host.getString(R.string.base_url_import_custom_rule)
        transfer.submit(R.string.base_url_import_read_error) {
            val result = currentManager.previewImport(json, draft, ids, mode)
            // 文件添加地址与手工表单遵守同一宿主规则；既有候选继续允许选择或修改备注。
            val checked = if (result is ImportResult.Ready && rule != null &&
                result.draft.environments.any { environment ->
                    val existing = draft.environments.firstOrNull { it.id == environment.id }?.urls.orEmpty()
                    environment.urls.any { candidate ->
                        existing.none { it.configKey == candidate.configKey && it.url == candidate.url } &&
                            !rule.matcher(candidate.url).matches()
                    }
                }
            ) ImportResult.Failure(ImportFailureReason.VALIDATION, ruleError) else result
            ConfigurationTransferState.Outcome.Preview(
                checked, base, revision
            )
        }
    }

    private fun showImportPreview() {
        val preview = transfer.preview ?: return
        val summary = preview.changes.joinToString("\n\n") { change ->
            val type = when (change.type) {
                ImportChangeType.ENVIRONMENT_ADDED -> R.string.base_url_import_environment_added
                ImportChangeType.CANDIDATE_ADDED -> R.string.base_url_import_candidate_added
                ImportChangeType.CANDIDATE_REMOVED -> R.string.base_url_import_candidate_removed
                ImportChangeType.REMARK_CHANGED -> R.string.base_url_import_remark_changed
                ImportChangeType.SELECTION_CHANGED -> R.string.base_url_import_selection_changed
                ImportChangeType.LOCAL_PRESERVED -> R.string.base_url_import_local_preserved
            }
            listOfNotNull(
                "[${change.environmentId}] ${host.getString(type)}",
                change.configKey?.let(businessTitle), change.url,
                change.previous?.let { host.getString(R.string.base_url_import_before, it) },
                change.current?.let { host.getString(R.string.base_url_import_after, it) }
            ).joinToString("\n")
        }.ifEmpty { host.getString(R.string.base_url_no_changes) }
        val modeLabel = host.getString(if (transfer.mode == ImportMode.MERGE) R.string.base_url_import_merge else R.string.base_url_import_replace)
        val dialog = AlertDialog.Builder(host)
            .setTitle(host.getString(R.string.base_url_import_preview, modeLabel))
            .setMessage(host.getString(R.string.base_url_import_draft_only) + "\n\n" + summary)
            .setNegativeButton(android.R.string.cancel) { _, _ -> transfer.clear() }
            .setPositiveButton(R.string.base_url_import_apply, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (manager?.snapshot()?.revision != transfer.previewRevision || editor.draft?.let(StateCodec::encode) != transfer.previewBase) {
                    transfer.stage = ConfigurationTransferState.Stage.IMPORT_SELECTION
                    dialog.dismiss()
                    showError(host.getString(R.string.base_url_import_stale))
                    return@setOnClickListener
                }
                if (!fitsImportBudget(preview.draft)) {
                    dialog.dismiss()
                    transfer.clear()
                    showError(host.getString(R.string.base_url_import_capacity))
                    return@setOnClickListener
                }
                editor.draft = preview.draft
                editor.invalidKey = null
                transfer.clear()
                dialog.dismiss()
                render()
                showError(host.getString(R.string.base_url_import_applied))
            }
        }
        dialog.setOnCancelListener { transfer.clear() }
        transferDialog = dialog
        present(dialog) {
            if (transferDialog === dialog) transferDialog = null
        }
    }
}
