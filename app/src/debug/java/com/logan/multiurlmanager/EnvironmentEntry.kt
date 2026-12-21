package com.logan.multiurlmanager

import android.app.Activity
import android.view.View
import com.logan.multiurlmanager.library.UrlManagerUi

internal fun Activity.bindEnvironmentEntry(button: View) {
    button.setOnClickListener { UrlManagerUi.open(this) }
}
