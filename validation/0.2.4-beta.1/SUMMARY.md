# DSRO 0.2.4-beta.1 验证记录

对齐 BeLoong Core 1.1.1（`ccd7a1b`）的依赖：龙生 2.0.78（`curse 10073669`）、GeckoLib 4.9.6（`curse 9939003`）。依赖哈希、源码比对范围与本机构建 jar 的检查见 [dependencies.json](dependencies.json)。

| 检查 | 结果 |
| --- | --- |
| 编译与 Java 测试 | 49 项通过（[列表](java-tests.json)）。`ContractTest` 用真实的 DS 2.0.78 / GeckoLib 4.9.6 jar 检查纹理、龙魂、低端、GPU、重渲染复用各组契约，全部满足；平面法线规则识别为 `FACING`，改动 `renderCube` 的调用后识别为 `LEGACY` 或缺失 |
| CPU 几何 | `CpuGeometryTest` 将 FACING 路径与 GeckoLib 4.9.6 自己的 `renderCube` 逐位比对（3 个面方向 × 4 个法线 × 5 种尺寸 × 3 种旋转 × 前后两种位置），平面面的取反与保留两种情况都覆盖到；LEGACY 路径保持原调用顺序 |
| OpenGL | [gl-results.json](gl-results.json)：Mesa llvmpipe（GL 4.5，软件渲染，Xvfb）。原有检查全部通过；新增的平面法线检查在透视和正交两种排序、标准 36 字节与 Iris 54 字节两种格式下，着色器输出与 Java 参照一致，GL error = 0。**不是真实显卡驱动** |
| NPC 适配 | `OptionalNpcAdapterTest`：三个 NPC 都在时全部启用；没有白龙的旧 Core 只启用末和地黄龙；单个 NPC 继承关系改变或缺类只关闭它；基础类缺失或字节码不可读时整体关闭。发布 jar 不含 Core 类，也没有 Core 类引用 |
| 发布 jar | `neoforge.mods.toml` 仍只声明龙生为可选 `[0,)`，没有 GeckoLib 或 Core 下限；17 个客户端 Mixin 不变 |

## 未验证

本轮没有启动游戏。以下需要实机确认：

- 新版龙生 / GeckoLib 下玩家、龙魂、物品栏预览的实际画面，尤其是平面立方体（如翼膜）的光照与原版一致。
- Iris 光影与阴影通道下的 GPU 路径（阴影通道的顶点排序按捕获时记录）。
- 白龙 NPC 的 GPU 合批、CPU 回退与低端模式动画节奏；`NpcSmokeProbe` 已改为轮流生成末、地黄龙、白龙，但没有运行。
- 旧 Core 0.10.1 / 旧 GeckoLib 4.9.3 组合下的退化路径（只有单元测试覆盖）。
- 性能：没有采样，不宣称收益。
