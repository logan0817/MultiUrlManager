# MultiUrlManager 文档

[2.0 快速接入](../README.md#快速接入) · [Demo](../README.md#demo) · [1.x 迁移指南](migration-2.0.md) · [1.3.1 中文](stable-1.3.1.md#快速接入) / [English](stable-1.3.1-en.md)

## 基础接入 · 2.0.0

[首页教程](../README.md#快速接入)包含 Debug 与 Release 配置、初始化、[常用 API](../README.md#常用-api)、[管理页](../README.md#调试管理页)和 [Retrofit](../README.md#retrofit-接入)。仅需固定生产地址时，按[正式包配置](../README.md#正式包固定生产环境)接入核心即可。

## 进阶 · 按任务查找

| 任务 | 阅读入口 |
| --- | --- |
| 用代码切换、处理失败 | [切换环境](advanced.md#用代码切换) · [常见问题](../TROUBLESHOOTING.md) |
| 在同一环境配置订单、登录和备用地址 | [多业务 JSON](advanced.md#增加第二个业务) · [选择、添加和恢复](advanced.md#选择添加和恢复) |
| 修改前给用户看差异 | [批量操作](advanced.md#一次保存多项修改) · [先预览再提交](migration-2.0.md#调用迁移) |
| 自动刷新页面 | [监听变化](advanced.md#监听变化) · [接收保存结果](editor.md#需要在保存后刷新自己的页面) |
| 接入混合业务或原生网络 | [Retrofit Tag](routing.md#只有混合业务才需要-tag) · [原生 OkHttp](routing.md#原生-okhttp) |
| 导入或导出团队地址 | [文件交换与冲突规则](configuration-transfer.md) |
| 只允许正式包访问生产地址 | [固定环境和打包范围](../README.md#正式包固定生产环境) |
| 使用代码定义环境、限制域名、从 Java 调用 | [代码定义](migration-2.0.md#代码定义) · [Java 回调](migration-2.0.md#java) |
| 从 1.x 升级并保留设备上的选择 | [迁移对照表](migration-2.0.md) |

## 维护框架

[模块和验证命令](maintaining.md) · [架构与验收记录](plans/v2.0.0-implementation-plan.md) · [贡献指南](../CONTRIBUTING.md) · [更新记录](../CHANGELOG.md) · [CI 验收与发布流程](ci-and-release.md)

## 1.x 参考资料

以下文档沿用历史接口。特别注意 1.x 的核心库包含页面，2.0 需要另加 UI 模块。

[配置格式](configuration.md) · [API 和线程约定](api.md) · [页面与主题](ui-and-network.md) · [旧版网络拦截器](network-routing.md) · [从 1.0.x 迁移](migration-1.1.md)
