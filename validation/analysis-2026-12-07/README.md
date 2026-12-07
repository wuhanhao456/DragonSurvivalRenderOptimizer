# Issue #3、#5、#6 分析（2026-12-07）

在 Linux 容器里完成：#3 的启动对照用 Xvfb＋Mesa llvmpipe 无头客户端；#5 用 CPU 微基准；#6 分析 0.2.3-beta.1 复测已有的帧时间序列（`validation/0.2.3-beta.1/retest-2026-12-06/frames`）。这里没有真实显卡，也没有测试整包，所以不产生新的性能结论。

## #3 动画解析错误与 MountingBone：与 DSRO 无关

**动画解析错误来自龙生 2.0.71 自带的动画数据。** 用 `tools/launch_linux_probe.py --probe load` 只加载资源、不进世界，每组跑一次（[记录](issue3-animation-load.json)）：

| 龙生 | GeckoLib | DSRO | `Unable to parse animation` |
| --- | --- | --- | --- |
| 2.0.71 | 4.9.3 | 无 | `mass_buff` ×4、`flapping_wings_standing` ×2 |
| 2.0.71 | 4.9.3 | 0.2.4 | 同上，完全一致 |
| 2.0.71 | 4.9.6 | 无 | 同上 |
| 2.0.78 | 4.9.6 | 无 | 0 |
| 2.0.78 | 4.9.6 | 0.2.4 | 0 |

每条错误都带 `Failed to parse expression 'easeoutsine'`。原因是龙生 2.0.71 的 `dragon_north.json`（`mass_buff`、`flapping_wings_standing`）和 `dragon_south.json`（`mass_buff`）把缓动名 `easeOutSine` 写进了关键帧的 `vector` 数组（例如 `bones/MagicCirclePart1M/rotation/vector/0`），而这个位置应该是数值或 MoLang 表达式，缓动名应写在 `easing` 字段。GeckoLib 解析失败后丢弃整段动画，所以这些动画在 2.0.71 下不会播放。龙生 2.0.78 修正了这些文件，换 GeckoLib 版本没有影响。DSRO 0.2.4 对齐的正是龙生 2.0.78。

测试整包日志里还有 `attack_single`、`climb`、`empty`，它们在两个龙生版本单独加载时都不出现，应来自整包自带的资源（如 KubeJS 覆盖）。这里没有整包，无法逐个核对，但它们同样在资源加载阶段由 GeckoLib 解析。DSRO 的 17 个 Mixin 只作用于渲染、纹理、缓冲区和每帧的 `GeoModel.handleAnimations`，不涉及 GeckoLib 的动画或模型加载。

**MountingBone 是龙生的数据检查。** 龙生在 `DragonModel.getModelResource` 中调用 `validateMountingBone`：龙形标为可骑乘、而烘焙模型里没有名为 `MountingBone` 的骨骼时，对每个模型记录一次错误。`tundra_body_human`、`aether_body_human` 两个龙形和 `liebel.geo.json`、`qinglong.geo.json` 两个模型都来自整包的 KubeJS 资源，龙生 jar 里没有。DSRO 对 `DragonModel` 只改 `dynamicTexture` 与 `getTextureResource`，不读写骨骼。修复应在整包：给两个模型加上 `MountingBone` 骨骼，或把这两个龙形设为不可骑乘。

## #5 重渲染复用的一致性检查成本

`gradlew poseCheckBench`（[源码](../../src/test/java/top/wu949/dsbr/optimizer/gpu/RerenderPoseCheckBenchmark.java)，[三次运行输出](issue5-pose-check-bench.txt)）用 GeckoLib 的真实 `GeoBone`、龙生模型的骨骼数（272）比较三种等价检查。容器 CPU 为 2.1 GHz Xeon，三次运行的中位数：

| 检查方式 | 骨骼全部相同（复用命中） | 第 1 根骨骼不同 | 最后 1 根骨骼不同 |
| --- | ---: | ---: | ---: |
| 现行：读入暂存数组，再两次 `Arrays.equals` | 1.33 µs | 0.83–0.90 µs | 1.22–1.32 µs |
| 边读边比（`floatToIntBits`），不写暂存数组 | 5.4–5.7 µs | 0.01 µs | 5.4–5.7 µs |
| 边读边比（每根骨骼原始位异或，有差异再精确比较） | 2.7–2.8 µs | 0.02 µs | 2.6–2.9 µs |

两种替代方案在 20 万次随机修改（含 ±0 与 NaN）中与现行检查结果全部一致，但在最常见的命中情况下慢 2–4 倍。现行方案的读取是紧凑循环，比较由 JDK 向量化完成；省下的写入抵不过逐字段分支。它们只在早期出现差异时更快，而复测中 543,808 次复用没有一次未命中。**结论：保留现行实现，不改代码。**

量级估计：运行时探针中每次基础通道对应 2 次重渲染复用（`RERENDER_POSE_REUSED` 142 / `POSE_UPLOAD` 71），加上提交时的 1 次检查，每条龙每帧检查 3 次。12 玩家约 36 次 × 1.33 µs ≈ 0.05 ms/帧，约为复测中 2.44 ms 姿态捕获阶段的 2%。这是容器 CPU 上的数字；在复测机器上运行 `poseCheckBench` 可得到该机器的绝对值。基础通道的状态记录（`state()`，约 0.8 µs）是建立模板所必需的。

## #6 Unbound＋复用时超过 100 ms 的帧

数据来自 0.2.3-beta.1 复测，每个条件只有 1 个 60 秒窗口，复用关闭为 stage 4、开启为 stage 5，同一个 jar（[统计](issue6-long-frames.json)）。

| 条件（3 个场景合计 3 分钟） | >50 ms | >70 ms | >100 ms |
| --- | ---: | ---: | ---: |
| 无光影，复用关闭 | 18 | 4 | 0 |
| 无光影，复用开启 | 14 | 6 | 0 |
| Unbound，复用关闭 | 13 | 5 | 0 |
| Unbound，复用开启 | 21 | 9 | 2 |

- **长帧在所有条件下都有，并且有固定节奏。** 12 玩家窗口中，长帧成组出现：无光影约每 9.5 秒一组，Unbound 约每 11–12.9 秒一组；复用关闭和开启的节奏相同，常在 1–1.3 秒后跟一个较小的尖峰。复用关闭时也有同样的周期，说明来源是周期性的后台事件，不是复用本身产生的。
- **差异还不能归因于复用。** Unbound 下 >50 ms 帧 13→21，单侧二项检验 p≈0.12；>100 ms 的 2 帧 p=0.25。每个条件只有一个窗口，测试顺序也固定。12 玩家 Unbound 的 0.1% Low 只由 3（关闭）和 4–5（开启）帧决定，一帧 121 ms 就足以造成 −21.6%。
- **代码检查没有发现复用路径的阻塞点。** 复用不做 GPU 同步或读回；共享姿态缓冲区每帧只孤立一次，之后用不同步映射写入；每次基础通道只新建一个小记录对象。每 256 个批次一次的 `glGetError` 抽查在复用关闭时同样存在。
- **最可能的来源是 Java GC，但尚未证实。** "主尖峰＋约 1 秒后的次尖峰"的形状与 G1 的并发开始（年轻代）暂停及随后的 Remark 暂停一致，Java 工作集约 10 GiB 也会让并发周期频繁发生。复测没有记录 GC，所以这只是假设。

**为下一轮复测准备的记录**：验证 jar 的 `ProbeFrames` 现在会在每个帧序列旁写出 `<场景>.gc.csv`。它通过 JVM 的 GC 通知记录每次 GC 的收集器、动作、原因、开始时间（与帧序列同一时间轴，毫秒）和时长，不使用分析器，也不在渲染线程做任何工作，所以不违反正式采样不得录制 JFR 的规则。`tools/frame_gc.py <场景>.csv` 会把每个长帧与重叠的 GC 暂停对应起来。[冒烟运行](gc-capture-smoke)（软件渲染、12 条龙、30 秒，不是性能证据）记录到 3 次 G1 年轻代暂停和 2 次 G1 并发周期暂停（Remark 与 Cleanup，JVM 报告的原因为 `No GC`）。其中第一次并发暂停出现在一次年轻代暂停（原因为 `CodeCache GC Threshold`）后约 0.45 秒。输出格式与时间对齐均已验证。

建议的复测方法：Unbound 12 玩家按关、开、关、开交替，每个条件至少 3 个窗口；用 `frame_gc.py` 统计长帧与 GC 暂停的重合。若长帧与 G1 暂停重合，缓解办法在整包启动器的 JVM 参数（堆大小、G1 参数或改用 ZGC），而非 DSRO；若不重合，再用 `tools/launch_probe.py --jfr` 单独录一个诊断窗口查看光影与区块后台任务。
