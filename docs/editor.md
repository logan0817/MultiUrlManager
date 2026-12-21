# 给调试页面加一个切换入口

[基础接入](../README.md#快速接入) → **管理页** → [让网络请求跟随切换](routing.md)

管理页基于已安装的核心库。选择环境、编辑地址和导入文件都先写入草稿，只有保存成功才影响请求。

## 1. 添加管理页

```kotlin
dependencies {
    debugImplementation("io.github.logan0817:multiurlmanager-ui:2.0.0")
}
```

管理页 Activity 由库清单注册。使用 `debugImplementation` 时，所有 UI 类引用放在 `src/debug`。

## 2. 打开管理页

调试页直接调用 `UrlManagerUi.open(activity)`。如果入口在 `src/main`，可按构建变体提供同名函数，让公共代码只调用 `bindEnvironmentEntry(button)`。

`src/debug`

```kotlin
import android.app.Activity
import android.view.View
import com.logan.multiurlmanager.library.UrlManagerUi

fun Activity.bindEnvironmentEntry(button: View) {
    button.setOnClickListener { UrlManagerUi.open(this) }
}
```

`src/release` 和其他未依赖 UI 的变体

```kotlin
import android.app.Activity
import android.view.View

fun Activity.bindEnvironmentEntry(button: View) {
    button.visibility = View.GONE
}
```

`BuildConfig.DEBUG` 无法消除编译期对 UI 类的依赖。正式包还应[限制可用地址](../README.md#正式包固定生产环境)。

## 3. 验证草稿和保存

按首页 Debug 配置，首次打开为 Production。切到 Development 后取消并放弃修改，`orderBaseUrl()` 仍返回 `https://order.example.com/`。重新选择并「保存并生效」后返回 `https://order.dev.example.com/`，重启后保持不变。

首页的精简配置每个环境只有一个订单地址。想只切换某个业务，点该分组右侧的加号添加备用地址，再点选并保存。搜索框支持业务名称、地址和备注。更多菜单中的「检查配置」显示**已经保存**的环境和版本号。

## 需要在保存后刷新自己的页面

需要知道本次编辑的结果时，用 `UrlManagerContract` 替代 `open`。示例使用宿主直接依赖的 AppCompat。仅使用 `open` 时无需更换 Activity 基类。

```kotlin
import androidx.appcompat.app.AppCompatActivity
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UrlManagerContract

class DebugSettingsActivity : AppCompatActivity() {
    private val editor = registerForActivityResult(UrlManagerContract()) { saved ->
        // 取消或没有实际变更时，无需刷新。重新读取以包含可能的后续提交。
        if (saved?.changed == true) {
            title = MultiUrlManager.get().currentEnvironment.name
        }
    }

    fun openEditor() = editor.launch(null)
}
```

取消返回 `null`。成功结果包含 `environmentId`、`revision` 和 `changed`。同一配置再次保存可能返回 `changed=false`。从管理器查询最新地址即可。要接收其他页面或代码提交的变更，使用[状态订阅](advanced.md#监听变化)。

[查看深色和横屏截图](migration-2.0.md#管理页布局) · [调试团队交换配置](configuration-transfer.md#两台设备如何交换) · [文档目录](README.md)
