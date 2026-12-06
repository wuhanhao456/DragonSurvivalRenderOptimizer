# DSRO 0.2.3-beta.1 性能复测

2026-12-06 至 12-07（Europe/Berlin） · RTX 5060 Ti · 冻结 BeLoong 测试整包

## 结论

- **较重场景开启姿态复用后，平均 FPS 提高 22.6%–36.7%，1% Low 提高 5.9%–23.4%。** 12 玩家、17 龙魂＋8 NPC 在两种光影条件下的 P99 帧时均缩短。六组均通过原短测使用的保护线（平均 FPS 和 1% Low 各最多退步 5%）。单玩家结果在两种光影条件下方向不同，每条件仅一轮。 [逐场景证据](evidence.json)
- **Unbound 仍出现两次超过 100 ms 的帧。** 开启复用的 12 玩家组平均 FPS 提升 36.7%，同时 0.1% Low 下降 21.6%。尾部样本很少，本轮无法确定尖峰原因。 [长帧 Issue #6](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/6)
- **资源重载复现了 beta 的 Iris 纹理绑定错误。** 同一场景用 0.2.3 正式 JAR 重跑，OpenGL 1282 从 1 次降到 0 次。 [重载 Issue #7](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/7)

## 帧时间与 FPS

各单元格为关闭复用 → 开启复用。场景后缀 `-off` 指低端模式关闭，两组相同。

| 光影 | 场景 | 平均 FPS | 1% Low FPS | 0.1% Low FPS | P95 帧时（ms） | P99 帧时（ms） |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 关闭 | 1 玩家 | 273.5 → 261.2 (-4.5%) | 72.8 → 71.3 (-2.1%) | 28.6 → 30.3 (+5.9%) | 7.30 → 7.43 | 9.74 → 10.47 |
| 关闭 | 12 玩家 | 64.8 → 81.2 (+25.3%) | 27.0 → 33.3 (+23.4%) | 14.3 → 13.8 (-3.3%) | 21.49 → 17.95 | 26.00 → 21.29 |
| 关闭 | 17 龙魂＋8 NPC | 53.7 → 65.8 (+22.6%) | 25.3 → 30.3 (+19.9%) | 14.8 → 13.9 (-5.8%) | 24.73 → 20.68 | 30.21 → 24.23 |
| Unbound | 1 玩家 | 155.5 → 187.5 (+20.6%) | 59.8 → 64.3 (+7.6%) | 26.6 → 24.0 (-9.8%) | 10.38 → 8.94 | 12.78 → 11.07 |
| Unbound | 12 玩家 | 53.1 → 72.6 (+36.7%) | 25.5 → 28.1 (+10.1%) | 13.6 → 10.7 (-21.6%) | 25.59 → 18.99 | 30.20 → 23.34 |
| Unbound | 17 龙魂＋8 NPC | 46.2 → 58.4 (+26.4%) | 24.5 → 25.9 (+5.9%) | 12.8 → 12.7 (-0.8%) | 28.60 → 22.88 | 32.80 → 26.73 |

![六组短测的平均 FPS 和 1% Low 变化](fps-change.svg)

Unbound 开启复用时，单玩家第 5226 帧为 106.54 ms，12 玩家第 2688 帧为 120.88 ms。12 玩家组的 0.1% Low 取最慢 5 帧的均值倒数。相应帧附近的日志未见关联渲染错误，本轮未录制同步 JFR。 [Unbound 一玩家帧序列](frames/unbound-on-players-1-off.csv.gz) · [Unbound 十二玩家帧序列](frames/unbound-on-players-12-off.csv.gz)

## 渲染阶段及资源

| 光影 | 场景 | 渲染区间（ms/帧） | 姿态捕获（ms/帧） | Java 工作集峰值（GiB） | 5060 Ti 利用率中位数 |
| --- | --- | ---: | ---: | ---: | ---: |
| 关闭 | 1 玩家 | 2.40 → 2.53 | 0.28 → 0.16 | 9.60 → 9.98 | 22 → 22% |
| 关闭 | 12 玩家 | 13.21 → 10.25 | 5.43 → 2.44 | 9.58 → 9.92 | 27 → 31% |
| 关闭 | 17 龙魂＋8 NPC | 16.36 → 13.08 | 7.26 → 3.88 | 9.54 → 9.91 | 19 → 17% |
| Unbound | 1 玩家 | 4.81 → 3.93 | 0.32 → 0.17 | 10.75 → 10.52 | 33 → 38% |
| Unbound | 12 玩家 | 16.26 → 11.74 | 5.71 → 2.43 | 10.76 → 10.54 | 29 → 45% |
| Unbound | 17 龙魂＋8 NPC | 19.12 → 15.01 | 7.38 → 4.11 | 10.74 → 10.52 | 21 → 26% |

12 玩家和混合场景的姿态捕获阶段每帧减少 2.99–3.38 ms。此阶段仍含基础通道遍历与复用的一致性检查，可以单独剖析检查成本。 [优化机会 Issue #5](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/5)

12 个正式采样窗口共记录 82,437 帧。开启组命中复用 543,808 次，记录到的复用未命中、CPU 回退和纹理读回各为 0。RTX 5060 Ti 的采样显存最高 663 MiB。DSRO 管理资源的估计峰值为 GPU 资源 71.9 MiB、纹理 15.0 MiB，四次清理后受管网格、纹理和低端姿态占用均为 0。 [计数及遥测](evidence.json)

额外在无光影下按三种场景运行逐字节验证，各预热 15 秒、采样 20 秒。70,500 次复用全部通过骨骼数据逐字节比对，123,064 次跟踪骨骼矩阵比较全部一致。该模式会执行额外遍历，其帧时序列单独留存。 [校验计数](evidence.json)

## 日志与资源重载

四次性能运行均正常退出。日志中的已确认问题包括以下几项。 [日志计数与摘录](evidence.json)

- 苔原人形 Liebel 与星界人形青龙的模型都缺少 `MountingBone`。同时有 GeckoLib 动画解析错误。配方引用和若干模型资源也有整包启动日志告警。 [资源 Issue #3](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/3)
- Iris 加载 Unbound 时找不到 `endFlashIntensity`，依赖它的末地闪光参数解析失败。对照测量在主世界进行，验证驱动确认 Unbound 在每个光影场景采样时处于启用状态。 [Iris 版本复核](#iris-版本复核)
- 资源重载单独检查。两版各复制相同离线世界，使用 Unbound、默认 GPU、1 名龙玩家和 4 个 NPC。探针调用一次资源重载。beta 在后续天空绘制调用 `glBindTextureUnit` 时记录 1 次 `GL_INVALID_OPERATION`（1282），0.2.3 正式版同流程为 0 次。两边的探针均返回 `pass=true`，该值只反映 GPU 与清理条件。正式版 JAR 的 SHA‑256 为 `ed6f9d16b346a78daa83149d57b5780a1e52abb9343e3b129932d1026a553bc1`。 [重载日志](evidence.json) · [既有修复提交](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/commit/a38e138bc87f6fbc9717a4cd24428aef326c1536)

## Iris 版本复核

原整包的 Iris `1.8.14-beta.1+mc1.21.1` 和 Sodium `0.8.13+mc1.21.1` 都与 Modrinth 官方附件逐字节一致。它们对应 Minecraft 1.21.1 NeoForge，且该 Iris 官方条目配对这版 Sodium。Modrinth 把该 Iris 条目标为 Release，文件名和发布说明均标明 Beta 1。不带 Beta 的官方稳定配对是 Iris 1.8.12 与 Sodium 0.6.13。 [Iris 1.8.14 Beta 1](https://modrinth.com/mod/iris/version/KduFYu4t) · [Iris 1.8.12](https://modrinth.com/mod/iris/version/t3ruzodq) · [Sodium 0.6.13](https://modrinth.com/mod/sodium/version/Pb3OXVqC)

| 1.21.1 NeoForge 精简客户端 | Unbound | 管线初始化时 `endFlashIntensity` 解析失败 |
| --- | --- | ---: |
| Iris 1.8.12 / Sodium 0.6.13 | r5.9 | 1 |
| Iris 1.8.14-beta.1 / Sodium 0.8.13 | r5.9 | 1 |
| Iris 1.8.12 / Sodium 0.6.13 | r5.7.1 | 0 |

精简对照的两个模组文件仅为 Iris 与 Sodium。Unbound r5.9 的配置引用了这两版 1.21.1 Iris 均未提供的 `endFlashIntensity`，对应游戏在 1.21.9 加入的末地闪光。按复测结果移除了原 DSRO 仓库的 Issue #4。 [Iris 上游同类日志](https://github.com/IrisShaders/Iris/issues/3326) · [Minecraft 1.21.9 更新说明](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-9)

版本复核还用 Iris 1.8.12 / Sodium 0.6.13 重做了 DSRO beta 的同场景 Unbound r5.9 资源重载。原整包的 Chloride 与 Reese’s Sodium Options 要求 Sodium 0.8，因此这个测试副本移除了这两个附属模组。仍复现 1 次 GL 1282，调用位置仍是 Iris 天空绘制绑定失效纹理。 [复测日志和附件哈希](iris-version-evidence.json) · [资源重载 Issue #7](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/7)

## 环境和复现

| 项目 | 设置 |
| --- | --- |
| 被测发布包 | `dsro-0.2.3-beta.1.jar`，标签提交 `4597efa82763cb0a5b2fdaa1e24c58e3f721649e`，SHA‑256 `c865cb328db1a61b4664231b8eb284877d8dcd86ebd306edda74f2ddef0acc1b` |
| 机器 | Windows Server 2025 Datacenter（26100），AMD EPYC 7F52，RTX 5060 Ti，NVIDIA 610.88，OpenGL 4.6 |
| 客户端 | Minecraft 1.21.1、NeoForge 21.1.248、Microsoft OpenJDK 21.0.11+10，堆上限 8 GiB |
| 模组 | 冻结 BeLoong 整包、Core 0.10.1、Dragon Survival 2.0.71、GeckoLib 4.9.3、Iris 1.8.14-beta.1、Sodium 0.8.13 |
| 条件 | 1280×720，视距 6，VSync 关闭、交换间隔 0，GPU 模式，关闭低端模式与详细诊断。Iris 始终安装，光影分别关闭与使用 Complementary Unbound r5.9 |
| 场景 | 离线平坦世界，固定相机 `(0,-52,36; yaw 180°, pitch 13°)`。1 玩家、12 玩家（三种模型），以及 17 龙魂＋8 NPC（4 末、4 地黄龙）和 1 名在场对照玩家 |
| 节奏 | 每个场景先预热 15 秒再采样 60 秒。新进程顺序为无光影关闭复用 → 无光影开启复用 → Unbound 开启复用 → Unbound 关闭复用，各组合一次 |

同一发布 JAR 的测试参数 `--stage 4` 关闭姿态复用，`--stage 5` 使用发布默认设置。测试驱动沿用原发布验证中保存的二进制，SHA‑256 为 `2cfd7977dd5be45d9f1467792102404c11b4420df1ad1d2facc3dbb1b68cbfa6`。模组包、启动清单、客户端 JAR、光影文件的哈希保存在 [证据 JSON](evidence.json)。 [原发布验证](../SUMMARY.md)

在 `0.2.3-beta.1` 标签的源码树下启动隔离客户端。每次启动都应传相同的 JAR、测试驱动与冻结整包。

```powershell
python tools/launch_probe.py --runtime <Minecraft-runtime> --manifest <NeoForge-manifest> --game-jar <Minecraft-client-jar> --pack <frozen-BeLoong-pack> --fullpack --iris --optimizer-jar <release-jar> --validation-jar <validation-jar> --heap 8G --low-end-scenes players-1-off,players-12-off,souls17-npc8-off --warm 15 --sample 60 --stage 4
```

复用组使用 `--stage 5`，光影组增加 `--shaderpacks --shader ComplementaryUnbound_r5.9.zip`。逐字节校验运行使用 `--stage 5 --verify-rerender`。客户端以离线测试身份运行，12 玩家中的远端角色由客户端合成。

## 指标口径和证据

- 每个场景的 [逐帧间隔 CSV](frames/) 记录真实显示循环边界，逐条核对了连续序号、正数帧间隔和累计时间。平均 FPS 为帧数除以采样时长。1% Low 和 0.1% Low 分别为最慢 1% 和 0.1% 帧的平均帧时间的倒数。P95 和 P99 按帧时间分位数计算。 [指标代码](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/blob/0.2.3-beta.1/tools/low_metrics.py)
- Java 工作集是采样到的进程驻留内存，含客户端、集成服务器及整包装载开销。GPU 利用率和显存由 `nvidia-smi` 约每 5 秒采样一次，是整张卡的观测值。按场景截图写入时间与帧 CSV 时间对齐，使用完全落在采样窗口内的遥测间隔。
- 证据 JSON 保留完整的阶段计数、最慢帧、超过 16.7／33.3／50 ms 的帧数、GPU 批次与 DSRO 管理资源尺寸估计。逐帧数据的 SHA‑256 基于 gzip 解压后的 CSV。 [证据 JSON](evidence.json)
- 固定相机和每条件一次短测适用于这台机器的对照。实际多人网络、飞行、换装、其他光影和长时间稳定性仍待进一步测量。
