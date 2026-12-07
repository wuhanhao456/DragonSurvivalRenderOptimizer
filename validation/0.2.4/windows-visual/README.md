# DSRO 0.2.4 Windows 实机渲染验证

2026-12-07（Europe/Berlin） · RTX 5060 Ti · NVIDIA 610.88 · Windows Server 2025

## 结论

- 以 `main` 的 `905ae2a0731ecb31d2f2233deb979aa869c2639a` 构建并验证 `dsro-0.2.4.jar`。SHA‑256 为 `684638a636151865e638d573893dc5c60734ca16601bce5deb22f166079e84ee`。草稿上传的 JAR 与测试实例的 JAR 哈希一致。构建通过 49 项 Java 测试、19 项 Python 工具测试，以及 NVIDIA OpenGL 集成检查。 [OpenGL 证据](gl-results.json)
- 无光影 393 例，Unbound 394 例（含资源重载后复查）。637 个应走世界 GPU 路径的用例均有对应提交，48 次物品栏预览均有 CPU 几何提交。三次启动的日志均未记录 OpenGL 错误或 DSRO 错误，采样骨骼没有非有限值。重载后白龙记录 4,288 次 NPC GPU 通道提交，正常退出的两轮缓存均归零。 [逐场景证据](evidence.json)
- **已记录启动错误页二次崩溃**。旧翼麒麟 3.0.1 在龙生 2.0.78 上先出现 Mixin 注入失败。NeoForge 绘制错误页时，DSRO 又读取了尚未加载的客户端配置，随后退出。隔离测试包把翼麒麟升级到 3.3.5 后能够进入世界。 [DSRO Issue #9](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/9) · [翼麒麟 3.3.5](https://modrinth.com/mod/wing-kirin/version/3.3.5)

## 覆盖范围

| 对象 | 实测覆盖 |
| --- | --- |
| 龙种 | 从游戏运行时注册表枚举 17 个龙种；共 24 个种类与龙体组合，含洞穴龙五种基础龙体、新晶咒龙三个龙体、两种夜煞龙体，以及整包添加的人形 |
| NPC | 末、地黄龙、白龙。采用 Core 自带的本地调试可见性，让剧情锚点能同步到测试客户端 |
| 视角 | 固定外部正面、后方、左右侧、俯视、贴地低视角，以及真实玩家第一人称、第三人称背面和正面、物品栏预览 |
| 动作 | 龙种检查待机、走路、潜行、飞行与持剑挥动输入；NPC 检查待机、飞行、走路和攻击动画，末与地黄龙加测跳舞，白龙加测伸展 |
| 路径 | 同一角色使用 `VANILLA` 模式做正面参照，并在 `GPU` 模式检查各视角。光影组使用 Unbound r5.7.1，另外重载资源一次并复查白龙 |

- 核对真实 GeckoLib 动画控制器、骨骼有限值、GPU 通道与物品栏 CPU 提交计数。第一人称验证手持物与 HUD，角色全身由第三人称镜头覆盖。挥动输入未单独确认每个龙种具有专用挥砍动画。
- 无光影第一轮完成 24 个龙体，NPC 剧情可见性阻止锚点同步。使用 Core 调试视角的补测覆盖三类 NPC，并重做初次进世界没来得及出画的以太龙正面。补测与光影轮还发送了真实前进与潜行按键，因此可以核对 `walk` 与 `sneak_walk` 控制器。两组视角数据来自同一发布 JAR，测试驱动的修订由证据中的哈希标明。
- 测试按离线平坦主世界的画面与功能验收，骑乘、全套技能、联机、完整长测及其他光影包仍属后续范围。

对照审查了无光影和 Unbound 的外部多角度截图，以及第一／第三人称和物品栏的代表截图。两种模式下各角色均可见，未发现只在 GPU 模式出现的持续缺模、明显几何错位或大片错误材质。 [多角度截图](screenshots/)

## 已知问题

- 龙生日志为 6 个可骑乘龙体报告缺少 `MountingBone`。其中以太、机械、地黄与新晶咒的四个龙体是此次覆盖到的新样本，青龙与 Liebel 为原整包已知项。还观察到 GeckoLib 读取部分动画资源失败和盔甲材质回退。 [挂载骨骼 Issue #10](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/10) · [早期资源记录](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/3)
- Unbound r5.7.1 与 Iris 1.21.1 组合记录了 `BIOME_PALE_GARDEN` 的着色参数解析警告。实测场景为平坦主世界。 [Iris 上游记录](https://github.com/IrisShaders/Iris/issues/3326)

## 环境和证据

- Minecraft 1.21.1、NeoForge 21.1.248、Microsoft OpenJDK 21.0.11、Dragon Survival 2.0.78、GeckoLib 4.9.6、BeLoong Core 1.1.1（源码 `ccd7a1b` 构建）。官方 Iris 1.8.12 搭配 Sodium 0.6.13。1280×720，视距 6，VSync 关闭，8 GiB JVM 堆。
- 冻结整包的隔离副本升级了核心及对应依赖，包括 ViScriptShop 1.2.5、LDLib2 2.2.47、FTB Library 2101.1.36 和翼麒麟 3.3.5。测试副本排除了两个要求 Sodium 0.8 的附属、启动期报错的 CustomSkinLoader 与资源主题重载失败的 FTB Quests。关闭了龙生联网自定义皮肤显示。游戏内使用该实例内的资源与默认外观。
- 每个场景的计数、动作、相机位置和截图摘要见 [无光影龙体](plain-cases.csv)、[无光影补测](plain-recheck-cases.csv)、[光影轮](unbound-cases.csv)、[注册表和产物证据](evidence.json)。 [截图接触表](screenshots/)
