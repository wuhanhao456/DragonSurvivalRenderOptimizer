# DSRO 0.2.4 验证记录

0.2.4 由 0.2.4-beta.1 转正。正式 jar `dsro-0.2.4.jar` 的 SHA-256 为 `3f0cd5f900e25c11045ab28a1efffb6814bb3a80e8a0edc559a4cf11f3aeda62`。它和同一源码重新构建的 0.2.4-beta.1 jar（`60ce1e5e…348d`，与 [beta 记录](../0.2.4-beta.1/dependencies.json) 一致）都有 125 个条目，其中 98 个 class 逐字节相同，只有 `META-INF/neoforge.mods.toml` 的版本号不同。依赖仍是龙生 2.0.78（`curse 10073669`）和 GeckoLib 4.9.6（`curse 9939003`）。汇总见 [runtime-smoke.json](runtime-smoke.json)。

## 构建与离线检查

| 检查 | 结果 |
| --- | --- |
| Java 测试 | 49 项通过，与 beta 相同（[列表](java-tests.json)） |
| 工具测试 | `tools/test_*.py` 17 项通过 |
| OpenGL | [gl-results.json](gl-results.json)：Mesa llvmpipe（GL 4.5 core，软件渲染）。全部检查通过，GL error = 0。其中 `deletedTextureRemovedFromShaderSamplers` 和 `reloadDeletedSamplersClearedWithoutChangingLiveTextures` 覆盖 Issue #7 的采样器清理 |

## 游戏内检查（Linux 无头客户端）

用 `tools/launch_linux_probe.py` 启动：Xvfb＋Mesa llvmpipe，NeoForge 21.1.248，每次使用全新的 `dsbr-validation-*` 实例和离线身份。启动记录、各 jar 与配置的哈希见 [linux-launches.json](linux-launches.json)。

| 检查 | 结果 |
| --- | --- |
| 默认配置启动（[default-gpu-preview.json](default-gpu-preview.json)） | 全新配置启动为 GPU 模式，`flatNormals=FACING`、`rerenderReuse=true`。世界 GPU 绘制 108 次，物品栏预览 CPU 绘制 108 次，无回退。退出清理后纹理与网格缓存都为 0。日志中没有 GL 调试消息 |
| 完整运行时探针（[runtime-probe.json](runtime-probe.json)） | 外观不变时不重建纹理；改皮肤、改盔甲染色各只生成 1 次；恢复旧皮肤命中缓存；GPU 模式下发光层走 GPU；资源重载后继续工作；原版与 GPU 两种模式的物品栏预览都提交 CPU 几何，同时世界保持 GPU 绘制。截图：[世界](plain-gpu.png)、[物品栏](inventory-gpu.png)。清理后缓存为 0 |
| Iris 资源重载（[iris-reloads.json](iris-reloads.json)） | Iris 1.8.14-beta.1＋Sodium 0.8.13＋Complementary Unbound r5.9（SHA-256 `8b7a55b4…1344`），连续 3 次资源重载。GPU 路径保持启用，GL 错误计数为 0，清理后缓存为 0 |
| 缺少依赖启动（[missing-dependencies.json](missing-dependencies.json)） | 不装龙生和 GeckoLib 时正常进入标题界面；纹理与 GPU 补丁组都停用，并在 `missing=` 中列出缺失项 |

### Issue #7 对照

用同样的 Iris 重载场景跑了修复前的 0.2.3-beta.1 发布 jar（[iris-reloads-0.2.3-beta.1.json](iris-reloads-0.2.3-beta.1.json)）。它在这里同样没有 GL 错误，两次运行也都没有触发重载后的失效采样器清理（`RELOAD_DELETED_SHADER_SAMPLERS` 为 0）。GL 调试回调在这个环境是生效的：0.2.4 那次运行收到了 65 条着色器编译警告。所以软件渲染环境复现不了 Issue #7 的 GL 1282，上面的 Iris 重载只算回归冒烟检查。修复本身的证据是上面两项 OpenGL 检查，以及 0.2.3 在真实显卡上的整合包复测（[0.2.3 记录](../0.2.3/runtime-smoke.json)、[PR #1 对照](../pr1-20261205/result.json)）。

### Issue #4 告警

Iris 重载运行的日志里，Unbound 只有三种 uniform 告警（创建了 2 次管线，每次各出现一遍）：`endFlashFactor0`（`endFlashIntensity`）、`inPaleGarden`（`BIOME_PALE_GARDEN`）和 `inSulfurCaves`（`BIOME_SULFUR_CAVES`）。另有 `endFlashIntensityM, endFlashFactor1` 被列为无法工作。原因见 [兼容边界](../../COMPATIBILITY.md)：这是光影包为更新的 Minecraft 声明的变量，和 DSRO 无关。

### 环境调整

第一次完整运行时探针失败于物品栏一步（`Inventory preview did not submit CPU geometry`；记录为 `runtime-failed-skin-fetch`），在它之前的各步都已通过。原因是这个容器访问 GitHub API 被限流，龙生 2.0.78 用 `CompletableFuture.supplyAsync` 在公共线程池里不断重试玩家自定义皮肤下载。第二次资源重载因此卡在准备阶段，超过了探针固定的等待时间，只能看到加载遮罩。

之后的完整运行时探针和 Iris 重载两项使用 [dragonsurvival-client.toml](dragonsurvival-client.toml)：它就是龙生自动生成的客户端配置，只把 `render_custom_skin` 与 `render_other_players_custom_skins` 改为 `false`。探针测试的是龙生编辑器皮肤，不受这两项影响。默认配置启动与缺少依赖两项没有改配置。

## 未验证

- 真实显卡驱动：本版所有游戏内检查都在 Mesa 软件渲染下运行。
- 性能：没有采样，不宣称收益。
- BeLoong Core NPC（末、地黄龙、白龙）的 GPU 合批与整合包场景：没有加载 Core，只有单元测试覆盖。
- Iris 阴影通道下的画面正确性：只确认了管线工作和无 GL 错误，没有逐帧比对画面。
- 旧 Core 0.10.1 / 旧 GeckoLib 4.9.3 组合下的退化路径：只有单元测试覆盖。
