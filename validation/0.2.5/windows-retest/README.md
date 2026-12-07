# DSRO 0.2.5 Windows 实机复测

使用正式发布的两个客户端附件，在同一台 Windows Server 2025 主机上复测。客户端使用 Minecraft 1.21.1、NeoForge 21.1.248、Dragon Survival 2.0.78、GeckoLib 4.9.6、BeLoong Core 1.1.1、Iris 1.8.12 和 Sodium 0.6.13。显卡为 RTX 5060 Ti，NVIDIA 驱动为 610.88。构建提交为 `b124aaf`。 [正式版附件](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/releases/tag/0.2.5) · [JAR 摘要及改动文件](release-jars.json)

## Issue #9

两组使用同一份 Wing Kirin 3.0.1 和 ModernUI 3.13.0.1。Wing Kirin 的 `MagicHUDMixin` 在两个版本均因找不到注入目标失败。

- **0.2.4** 在 NeoForge 的加载错误界面调用 `GpuDispatcher.remember → enabled → MODE.get()`，因客户端配置未加载而二次崩溃，生成 `-client.txt` 报告。
- **0.2.5** 到达同一加载错误界面，保留 Wing Kirin 的错误。测试脚本观察了 40.3 秒，窗口仍响应。随后主动关闭窗口，客户端记录 `Stopping!`，未出现 DSRO 配置异常或 `-client.txt` 报告。NeoForge 仍生成一份记录原始加载失败的 `-fml.txt` 诊断。

[Issue #9](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/9) · [对照日志](issue-9-log-excerpts.txt) · [结构化结果](issue-9.json)

52 项 Java 测试、19 项 Python 工具测试以及 RTX 5060 Ti 的 OpenGL 检查均通过。 [OpenGL 结果](gl-check.json)

0.2.5 在关闭加载错误界面后返回 Windows 退出码 `0xC0000409`。移除 DSRO 和测试驱动的对照在同一界面保持响应，关闭后返回相同退出码。两组均未生成 Java 客户端崩溃报告。

## 渲染性能

两版使用同一份测试驱动、相同世界种子和固定第三人称视角。使用翼麒麟 3.3.5 正常进入世界，开启 DSRO 默认 GPU 路径，关闭低端模式和垂直同步。渲染分辨率 1280 × 720，视距 6 区块。无光影组保留 Iris 并关闭光影，光影组启用 Complementary Reimagined r5.9。每种组合测两次，每次预热 8 秒、记录 20 秒。测试使用 1 或 12 条洞穴龙，其中额外的龙由客户端模拟。 [Iris 1.8.12 的 Minecraft 1.21.1 官方发布页](https://modrinth.com/mod/iris/version/1.8.12%2B1.21.1-neoforge)

| 场景 | 0.2.4 平均 FPS | 0.2.5 平均 FPS | FPS 变化 | 0.2.4 P99 | 0.2.5 P99 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 无光影 · 1 条龙 | 294.0 | 305.9 | +4.1% | 9.0 ms | 9.3 ms |
| 无光影 · 12 条龙 | 112.2 | 110.2 | -1.8% | 17.3 ms | 18.5 ms |
| Reimagined · 1 条龙 | 159.3 | 165.1 | +3.6% | 14.5 ms | 13.3 ms |
| Reimagined · 12 条龙 | 56.9 | 55.8 | -1.9% | 29.8 ms | 30.9 ms |

平均 FPS 按两轮样本总帧数除以总采样时间计算。P99 是两轮各自 P99 帧时间的均值，数值越低越好。共采集 50,393 个完整帧间隔。原始记录包含每帧耗时。 [汇总数据](metrics.json) · [逐轮计数、帧时间与内存](per-run.json) · [原始帧间隔](frame-intervals.zip)

单龙场景的两轮波动大于版本间差异；12 龙的两版平均帧率相差约 2%，各版本的逐轮帧率范围有重叠。12 龙 P99 在两种光影设置下增加约 1.1–1.2 ms。每种组合只有两轮，现有数据无法把这一下降归因于 DSRO。0.2.4 有两帧超过 100 ms，分别与 120 ms、179 ms 的 G1 回收停顿在时间上重合。0.2.5 的采样没有超过 100 ms 的帧。

四次客户端运行的日志均未记录 OpenGL 或 DSRO 错误。每帧龙体 GPU 提交数在两版分别为 2 次和 24 次，未发现 CPU 回退或纹理读回。测试收尾时，两版网格与纹理缓存均清空。

本轮性能数据适用于固定机位、单机与上述两个龙数量。联机、移动区块、低端显卡与 NPC 压力场景未纳入；完整龙种矩阵见 0.2.4 的记录。 [0.2.4 全龙种与 NPC 渲染记录](../../0.2.4/windows-visual/README.md)
