# DSRO 0.2.4 兼容边界

- Minecraft 1.21.1、Java 21、NeoForge 21.1.248。
- 渲染模式只提供 `GPU` 与 `VANILLA`；`TEXTURES` 模式及命令已删除。旧配置值由 NeoForge 校正为默认 `GPU`，其余有效配置保留。GPU 能力不足、特殊材质或故障时的原 CPU 提交保护仍保留。
- 不锁定任何模组版本。验证版本为 Dragon Survival 2.0.78、GeckoLib 4.9.6、Iris 1.8.14-beta.1+mc1.21.1、Sodium 0.8.13+mc1.21.1、Core 1.1.1（与 BeLoong Core 1.1.1 的构建依赖一致）；其他版本在状态与日志中标为 `untested`。`neoforge.mods.toml` 不加版本下限，龙生仍为可选依赖。DS 2.0.71→2.0.78 与 GeckoLib 4.9.3→4.9.6 之间，各组 Mixin 的目标签名、字段与调用点均未变化。
- GeckoLib 4.9.4 起改了平面（零厚度）立方体的法线：旧版 `renderCube` 调用 `fixInvertedFlatCube` 逐轴取绝对值；新版对 `isFlatQuad` 为真且 `isFacingCamera` 为假的面整条取反，并跳过无旋转立方体的枢轴平移。启动时按 `GeoRenderer#renderCube` 的字节码识别已安装的规则（状态 `flatNormals=LEGACY|FACING`），CPU 回退、网格烘焙与计算着色器按同一规则计算；GPU 命令记录捕获时的顶点排序（透视或 `ORTHOGRAPHIC_Z`），不同排序不合批。两种都识别不了时记为 `missing=` 并关闭 GPU 与 CPU 几何补丁。
- 每组 Mixin（纹理、龙魂、低端支持、GPU、Iris）启动前检查目标方法签名、Shadow/Accessor 字段，以及 `@Redirect`/`@WrapOperation` 所需的方法内调用点；任一不符时只停用该组，并在 `/dsbr` 状态的 `missing=` 中列出缺失项。
- 龙魂另行检查 DS `DragonSoulRenderer` 方法及其中的假玩家与动画查询调用；普通玩家优化不依赖龙魂路径。
- GPU 要求 OpenGL 4.3。Iris 路径检查其批次钩子、反射成员及运行时 54 字节实体布局。
- 测试用 Iris `1.8.14-beta.1+mc1.21.1` 版本名带 beta，但它是 Minecraft 1.21.1 上最新的 Iris（Modrinth 2026-06-13 发布，类型为 release，比此前的 1.8.12 新），不是过时版本。
- Complementary Unbound r5.9 在 1.21.1 的 Iris 下会记录 `Failed to resolve uniform endFlashFactor0, reason: Unknown variable: endFlashIntensity`，并列出 `endFlashIntensityM, endFlashFactor1`。这是光影包自身的告警，与 DSRO 无关，也不影响画面：`shaders/shaders.properties` 第 277–279 行无条件声明末地闪光的自定义 uniform，而 `endFlashIntensity` 只有 Minecraft 1.21.9 起有末地闪光时 Iris 才提供；光影代码只在 `MC_VERSION >= 12109` 时声明和读取这些 uniform（`lib/uniforms.glsl` 第 104 行，`lib/common.glsl` 第 684–686 行在更低版本取消 `END_FLASHES`）。1.21.1 上任何 Iris 版本都不会提供该变量，换 Iris 不能消除告警，测试光影组合无需更换。同一文件第 272–273 行的 `inPaleGarden`（`BIOME_PALE_GARDEN`）和 `inSulfurCaves`（`BIOME_SULFUR_CAVES`）告警原因相同：1.21.1 没有这两个生物群系，uniform 保持 0。核对的 ZIP 与测试整包为同一文件（SHA-256 `8b7a55b4…1344`），0.2.4 的 Iris 重载检查中只出现这三种 uniform 告警。
- BeLoong Core 完全可选。只有龙生及其官方必需前置时可启动和使用优化；DSRO 不增加 Core、Iris、Sodium、Xaero、FancyMenu 或 KubeJS 的必需依赖。
- NPC 适配支持任意 Core 版本的末、地黄龙与白龙。先检查 `NpcRenderer`、`NpcEntity` 存在，再逐个 NPC 检查渲染器、实体、模型三类存在且渲染器继承 `NpcRenderer`；某个 NPC 不符只关闭它（状态列出已启用与跳过的 NPC），运行时再按渲染器检查默认几何接口，网格异常时隔离该渲染器。只使用类名字符串，不在类型签名或生产 Mixin 目标中引用 Core，不打包其代码或资源。缺少 Core 或结构不符时仅关闭 NPC 适配。
- 单个玩家的外观数据无法生成缓存键时，只让该玩家回到 DS 原路径；GL、合成失败或 DS 结构变化才全局停用纹理优化。未知 NPC、龙卷风及传送门使用原渲染。
- 物品栏与界面预览保持原 CPU 几何。需排序的透明材质、特殊消费器和自定义立方体几何保持原提交路径。
- 玩家、龙魂和 NPC 批次合并同一缓冲源与材质内渲染器类型、网格、顶点布局、Iris 属性和发光状态都相同的命令，中间夹着其他模型也会合并；队列只含不透明与加法发光材质，顺序不影响结果。不跨实体/阴影阶段。前 64 批及之后每 256 批检查一次 GL 错误。每条命令独占姿态直到绘制或丢弃，各实例光照、覆盖值、缩放和朝向独立。
- 重渲染姿态复用（`reuseRerenderPoses`，默认开启）只用于 DS 自己的 `DragonRenderer`（玩家与龙魂），不用于 NPC 或其他 GeckoLib 渲染器。DS 的发光层和盔甲层以 `isReRender=true` 在同一帧再次调用 `actuallyRender`；复用要求同一渲染器、实体和模型，根矩阵逐位相同，每根骨骼的旋转、位移、缩放、枢轴和隐藏标志逐位相同，且基础通道的全部骨骼都走 GPU 捕获、颜色／光照／覆盖值一致。任一不符就照常遍历。复用时跳过 GeckoLib 的骨骼遍历，只保留 `updateAnimatedTextureFrame`。启动时检查 `GeoRenderer.actuallyRender` 除遍历外没有其他调用、DS 两个渲染层仍以重渲染方式调用；不符时只关闭复用（状态显示 `rerenderReuse=false`）。其他模组若在重渲染的骨骼遍历中注入逐骨逻辑，可关闭此项。模板只在一次世界渲染内有效，计入网格预算。
- 同帧的本体、发光与盔甲共享不可变骨骼快照和矩阵上传，各通道另传颜色／光照／覆盖值；共享 SSBO 每帧 orphan，后续分配以不重叠的 `glMapBufferRange` 写入。容量不足仍按批次使用普通 `glBufferData` 上传。没有 persistent mapping 或新的本地库。CPU 回退仅在标准 Gecko 几何路径复用临时矩阵和向量，特殊消费器继续收到原来的顶点调用。临时存储可重入，计入预算并在清理时释放。
- NPC 网格解析异常只隔离对应渲染器；共享 GL 能力、shader 或驱动故障仍使用统一 GPU 回退。纹理优化独立保留。
- 模式切换、资源重载、退出世界与断线统一清理。严重 GPU 故障停用本次会话的 GPU，计算故障回放已保存姿态；修复后重启。
- 发现独立 `beloong_render_optimizer` 时关闭集成补丁，避免重复注入。
- mod ID 仍为 `dsbr`。旧 Bedrock/YSM 后端及 DS 2.0.67 兼容接管已移除；只有 `dsbr-optimizer-client.toml` 注册为可编辑配置。

低端支持默认关闭，独立于 GPU 后端。开启后只有 DS 玩家与已审查 Core NPC 降低动画求值频率；原 Gecko 时间推进和每帧坐标变换保留，每个对象恢复自己的局部骨骼姿态。还原姿态时保留 DS 当前渲染阶段负责的临时 Neck 可见性，避免将第一人称隐藏状态带入物品栏和定位计算。外观层只在执行阶段过滤，保留可变注册列表和资源重载。匹配不了静态基础皮肤时回退原缓存皮肤，编辑器使用原预览。

旧同帧动画复用原型在 alpha.5 Unbound 短测中未命中，未进入发布源集或配置；0.2.1 使用单独的跨帧局部姿态缓存，未重新启用那个实验。记录见 `experiments/frame-animations`。

0.2.4 正式 jar 的单元、契约、OpenGL 与软件渲染下的有界实机检查见 `validation/0.2.4`（类文件与 0.2.4-beta.1 逐字节一致）；0.2.4-beta.1 的检查见 `validation/0.2.4-beta.1`；0.2.3 正式 jar 的单元、OpenGL 和有界实机功能检查见 `validation/0.2.3`；原 beta 的配对短测保留在 `validation/0.2.3-beta.1`；最近一次完整功能验证仍是 `validation/0.2.1`；alpha.5 与 alpha.4 的历史证据保留。短测不替代完整兼容证明或三轮正式 Low 验收，未完成的范围会明确列出。

资源重载的 Iris 天空无效纹理警告曾在 alpha.4 同场景复现，历史调用栈见 [最终运行记录](validation/alpha5/RUNTIME.md)。0.2.3 起（提交 `a38e138`）清理释放后残留在 RenderSystem 的已删除采样器 ID：关闭自有纹理时解除匹配引用；Iris 重载后在世界绘制之前校验失效引用，直到加载遮罩结束，活纹理保持原样。不屏蔽 GL 错误或重建其他模组的纹理。具体对照结果与范围见 [PR #1 的验证记录](validation/pr1-20261205/result.json)。版本关系：0.2.3-beta.1（2026-10-18，`4597efa`）早于该修复，2026-12-06 复测时仍复现 1 次 GL 1282（Issue #7）；之后的 0.2.3 正式版、比它更新的 0.2.4-beta.1 和本 0.2.4 正式版都包含修复。0.2.4 的 OpenGL 回归检查（`deletedTextureRemovedFromShaderSamplers`、`reloadDeletedSamplersClearedWithoutChangingLiveTextures`）见 `validation/0.2.4`；同目录的 Iris＋Unbound 三次重载在 Mesa 软件渲染下无 GL 错误，但修复前的 0.2.3-beta.1 在该环境同样不报错，所以它只是回归冒烟检查，不能复现 Issue #7。

逐骨 CPU/GPU 计时和 `*_CPU_BONE` 归因只在 `detailedDiagnostics` 开启时记录；默认回退保留原顶点调用，不执行逐骨计时。缺少这些诊断键不代表没有 CPU 提交。`longFrames` 只保留最近 32 个 ≥100 ms 帧间隔及观测时刻，便于关联 JFR／GC 或重载日志；它不是卡顿原因判定。
