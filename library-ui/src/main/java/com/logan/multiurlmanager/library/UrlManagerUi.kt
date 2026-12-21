package com.logan.multiurlmanager.library

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.activity.result.contract.ActivityResultContract

/** 直接打开管理页。需要取消和保存结果时改用 [UrlManagerContract]。 */
object UrlManagerUi {
    @JvmStatic fun open(activity: Activity) {
        activity.startActivity(UrlManagerContract().createIntent(activity, null))
    }
}

/** 保存结果只传递环境 ID、配置版本与变更标记，完整地址从管理器重新获取。 */
data class UrlManagerResult(val environmentId: String, val revision: Long, val changed: Boolean)

/** 在 Activity 或 Fragment 创建时注册，以 null 启动。取消时返回 null，保存成功时返回 [UrlManagerResult]。 */
class UrlManagerContract : ActivityResultContract<Void?, UrlManagerResult?>() {
    override fun createIntent(context: Context, input: Void?) =
        Intent(context, BaseUrlManagerActivity::class.java).putExtra(COMPACT_RESULT, true)

    override fun parseResult(resultCode: Int, intent: Intent?): UrlManagerResult? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        return UrlManagerResult(
            intent.getStringExtra(BaseUrlManagerActivity.KEY_ENVIRONMENT_ID) ?: return null,
            intent.getLongExtra(BaseUrlManagerActivity.KEY_REVISION, 0),
            intent.getBooleanExtra(BaseUrlManagerActivity.KEY_CHANGED, false)
        )
    }
}

internal const val COMPACT_RESULT = "com.logan.multiurlmanager.compactResult"

internal val easeOut = PathInterpolator(0.23f, 1f, 0.32f, 1f)

/** 由 View 自己处理点击与取消，动画只响应触摸模式的按下状态。 */
internal fun View.pressFeedback() {
    fun scale(value: Float, millis: Long) = ObjectAnimator.ofPropertyValuesHolder(
        this, PropertyValuesHolder.ofFloat(View.SCALE_X, value), PropertyValuesHolder.ofFloat(View.SCALE_Y, value)
    ).apply {
        duration = millis
        interpolator = easeOut
    }
    val feedback = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed, android.R.attr.state_enabled), scale(.97f, 120))
        addState(intArrayOf(), scale(1f, 150))
    }
    fun mode(touch: Boolean) {
        stateListAnimator = if (touch) feedback else null
        if (!touch) {
            scaleX = 1f
            scaleY = 1f
        }
    }
    mode(isInTouchMode)
    viewTreeObserver.addOnTouchModeChangeListener(::mode)
}
