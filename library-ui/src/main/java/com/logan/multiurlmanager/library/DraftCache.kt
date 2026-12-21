package com.logan.multiurlmanager.library

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.util.AtomicFile
import java.io.File
import java.util.UUID

/** 仅保存系统重建需要的大草稿。应用私有缓存可能被系统回收，缺失时禁止覆盖正式配置。 */
internal class DraftCache(context: Context) {
    private val directory = File(context.cacheDir, "multiurl-editor")
    private var token: String? = null

    fun save(bundle: Bundle): String {
        directory.mkdirs()
        val now = System.currentTimeMillis()
        directory.listFiles()?.filter { now - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
        // 系统保存状态仅携带一个令牌，避免大草稿超过 Binder 事务限制。
        // 同一编辑会话复用文件，不同页面各自分配令牌，避免相互覆盖。
        val id = token ?: UUID.randomUUID().toString()
        val file = AtomicFile(File(directory, id))
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            val stream = file.startWrite()
            try {
                stream.write(parcel.marshall())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } finally { parcel.recycle() }
        token = id
        return id
    }

    fun restore(id: String): Bundle {
        require(UUID.fromString(id).toString() == id)
        token = id
        val data = AtomicFile(File(directory, id)).readFully()
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(data, 0, data.size)
            parcel.setDataPosition(0)
            requireNotNull(parcel.readBundle(javaClass.classLoader))
        } finally { parcel.recycle() }
    }

    fun clear() { token?.let { AtomicFile(File(directory, it)).delete() } }
}
