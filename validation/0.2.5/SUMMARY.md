# DSRO 0.2.5 验证记录

0.2.5 只修复 Issue #9：其他模组加载失败时，DSRO 在 NeoForge 加载错误界面读取未加载的客户端配置，二次崩溃并掩盖原始错误。

本目录检查的 `dsro-0.2.5.jar` 的 SHA-256 为 `0ec179786ab24eadda82149014a7c4eeccac5f0034e45dbeb0adf6de2de481e7`，在 Linux 容器上由本版源码构建。依赖仍是龙生 2.0.78（`curse 10073669`）和 GeckoLib 4.9.6（`curse 9939003`）。

## 与 0.2.4 的差异

对照 jar 由 0.2.4 源码（`53b408a`）重新构建，SHA-256 为 `3f0cd5f9…e62`，与 [0.2.4 的 Linux 验证 jar](../0.2.4/SUMMARY.md) 相同，说明构建可以复现。逐文件比对见 [jar-diff.json](jar-diff.json)：

- 两者都有 125 个条目，没有新增或删除。
- 98 个 class 中 91 个逐字节相同。改动的 7 个正是本次修复涉及的类：`OptimizerConfig`、`RenderOptimizer`、`GpuDispatcher`、`TextureCache`、`LowEndSupport`、`GeoRendererMixin`、`SkinDirtyMixin`。
- 另一处差异是 `META-INF/neoforge.mods.toml` 中的版本号。

## 修复内容

NeoForge 21.1.248 的 `ClientModLoader` 在加载出错时直接显示 `LoadingErrorScreen`，不加载客户端配置，也不启动 `NeoForge.EVENT_BUS`（源码注释写明此时 "config is not available"）。DSRO 的 Mixin 仍然生效：界面绘制文字时，`BufferSource.getBuffer` 的注入调用 `GpuDispatcher.remember → enabled → OptimizerConfig.MODE.get()`，`ModConfigSpec.ConfigValue#get` 抛出 `IllegalStateException: Cannot get config value before config is loaded.`。

新增 `OptimizerConfig.loaded()`（即 `ModConfigSpec#isLoaded`）。在读取任何配置值之前，以下位置都先检查它：

| 位置 | 配置未加载时 |
| --- | --- |
| `GpuDispatcher.enabled()`（`remember`、`admit`、重渲染复用都经过它） | 返回 false，不记录缓冲 |
| `TextureCache.enabled()` | 返回 false，皮肤与盔甲走原路径 |
| `LowEndSupport.enabled()` | 返回 false |
| `GeoRendererMixin` 的 CPU 暂存判断 | 不接管，调用原方法 |
| `SkinDirtyMixin` 的 dirty trace | 不记录调用栈 |
| `GpuDispatcher.maintenance()`、`RenderFrameEvent.Pre` | 跳过 |

`reuseEnabled` 改为先检查 `enabled()`，再读取 `reuseRerenderPoses`。配置加载后，上述位置的行为与 0.2.4 相同。

## 构建与离线检查

| 检查 | 结果 |
| --- | --- |
| Java 测试 | 52 项通过（[列表](java-tests.json)），比 0.2.4 多出 `ConfigLoadGateTest` 的 3 项 |
| 修复前对照 | 在 0.2.4 的开关代码上只加入 `loaded()` 方法，`ConfigLoadGateTest` 有 2 项以 `IllegalStateException` 失败，与 Issue #9 的异常一致；配置加载后的那一项通过 |
| 工具测试 | `tools/test_*.py` 19 项通过 |
| OpenGL | [gl-results.json](gl-results.json)：Mesa llvmpipe（GL 4.5 core，软件渲染）全部通过，GL error = 0 |

`ConfigLoadGateTest` 把各补丁组标记为已应用、不加载配置，检查三个开关都返回 false，`remember` 和 `maintenance` 不抛异常；再通过 FML 的 `LoadedConfig` 装入内存配置，确认 `GPU`／`VANILLA` 模式和 `lowEndGpuSupport` 都能正常切换开关。

## 未纳入本版验证的范围

- **加载错误界面的游戏内复现**：没有启动游戏，也没有用旧翼麒麟或其他会加载失败的模组复现加载错误界面。本次运行环境不允许执行下载的 NeoForge 安装器，因此没有搭建 Linux 无头客户端。
- **实机渲染、Iris 和 Core NPC**：没有重做。其余 91 个 class 与 0.2.4 逐字节相同，配置加载后的行为不变，所以 [0.2.4 的实机结果](../0.2.4/windows-visual/README.md) 仍可参考；但这不是对 0.2.5 jar 的实测。
- **性能**：没有采样。新增的检查只读取一个字段，开销可以忽略，但没有测量。
