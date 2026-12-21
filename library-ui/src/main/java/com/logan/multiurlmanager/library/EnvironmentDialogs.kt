package com.logan.multiurlmanager.library

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

internal class EnvironmentDialogs(
    private val activity: AppCompatActivity,
    private val show: (AlertDialog) -> Unit,
    private val apply: (UrlEditor.() -> Unit) -> Boolean
) {
    private fun dialog() = AlertDialog.Builder(activity).setNegativeButton(android.R.string.cancel, null)

    fun open(draft: UrlSnapshot, custom: Boolean) {
        val env = draft.environments.single { it.id == draft.environmentId }
        val options = mutableListOf(R.string.base_url_new_env, R.string.base_url_copy_env)
        if (custom) {
            options += R.string.base_url_rename_env
            if (draft.environments.size > 1) options += R.string.base_url_delete_env
        }
        show(dialog().setTitle(env.name).setItems(options.map { activity.getString(it) }.toTypedArray()) { _, index ->
            val action = options[index]
            if (action == R.string.base_url_delete_env) delete(env, draft.environments - env)
            else form(env, action)
        }.create())
    }

    private fun form(env: UrlEnvironment, action: Int) {
        val rename = action == R.string.base_url_rename_env
        val id = EditText(activity).apply {
            setHint(R.string.base_url_env_id)
            setSingleLine()
            visibility = if (rename) View.GONE else View.VISIBLE
        }
        val name = EditText(activity).apply {
            setHint(R.string.base_url_env_name)
            setSingleLine()
            if (rename) setText(env.name)
        }
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val space = (24 * resources.displayMetrics.density).toInt()
            setPadding(space, space / 2, space, 0)
            addView(id)
            addView(name)
        }
        val prompt = dialog().setTitle(action).setView(form).setPositiveButton(android.R.string.ok, null).create()
        prompt.setOnShowListener {
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = id.text.toString().trim()
                val title = name.text.toString().trim()
                val success = apply.invoke {
                    if (rename) renameEnvironment(env.id, title) else {
                        createEnvironment(key, title, env.id.takeIf { action == R.string.base_url_copy_env })
                        switchEnvironment(key)
                    }
                }
                if (success) prompt.dismiss() else name.error = activity.getString(R.string.base_url_invalid_env)
            }
        }
        show(prompt)
    }

    private fun delete(env: UrlEnvironment, others: List<UrlEnvironment>) {
        show(dialog().setTitle(R.string.base_url_replace_env)
            .setItems(others.map { it.name }.toTypedArray()) { _, index ->
                val next = others[index]
                show(dialog().setMessage(activity.getString(R.string.base_url_delete_environment_confirm, env.name, next.name))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        apply.invoke { switchEnvironment(next.id); deleteEnvironment(env.id) }
                    }.create())
            }.create())
    }
}
