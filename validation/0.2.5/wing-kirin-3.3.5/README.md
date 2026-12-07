# 翼麒麟 3.3.5 与 DSRO 0.2.5 同屏兼容测试

2026-12-07 在 Windows Server 2025、RTX 5060 Ti（NVIDIA 610.88）上测试。使用 Minecraft 1.21.1、NeoForge 21.1.248、Dragon Survival 2.0.78、GeckoLib 4.9.6、正式版 DSRO 0.2.5、Iris 1.8.12 和 Sodium 0.6.13。光影组使用 Complementary Unbound r5.7.1。 [DSRO 0.2.5](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/releases/tag/0.2.5) · [Iris 正式附件](https://modrinth.com/mod/iris/version/1.8.12%2B1.21.1-neoforge)

翼麒麟用 Modrinth 的 Minecraft 1.21.1 NeoForge 最新正式附件 `3.3.5`，SHA-256 为 `154c19fe2bc9e5acfe471ad07082ffc782343ae78af25bc6b00359a3178b7a11`。JAR 内声明需要 Dragon Survival 2.0.72 或更新版本。 [Modrinth 正式附件](https://modrinth.com/mod/wing-kirin/version/3.3.5) · [CurseForge 版本列表](https://www.curseforge.com/minecraft/mc-mods/wing-kirin/files/all)

## 场景

同一世界放置 **8 条龙，7 个龙种**。本地单机玩家使用翼麒麟 `center`，另有一个客户端模拟的翼麒麟 `east`，以及洞穴龙、海洋龙、森林龙、苔原龙、冰焰龙和星辰龙。精简组使用翼麒麟 JAR 注册的 `wing_kirin:center` 与 `wing_kirin:east`。BeLoong 整包的 KubeJS 物种定义使用 `dragonsurvival:center` 与 `dragonsurvival:east`，因此整包也单独测试。 [精简环境附件摘要](stock-fixture.json)

相同机位分别切换 DSRO 的 `VANILLA` 和 `GPU` 模式，拍摄前方、后方和高位斜角，另外采样地面位移与挥击输入、混合悬停，以及打开 HUD 的画面。采样器逐帧统计同一帧中实际进入 GeckoLib 模型渲染的八个玩家，并记录骨骼数值和动画片段。悬停场景在两种模式下均观察到翼麒麟 `fly_idle`。地面组使用脚本移动与挥击，翼麒麟控制器保持 `idle`；这组用于检查移动和 HUD 时的渲染。技能效果、骑乘和真实联机未纳入。

![Unbound 光影下同屏的八条龙](screenshots/wing-kirin-mixed-front.jpg)

## 结果

| 测试环境 | 场景数 | 8 条龙均进入渲染的帧 | GPU 玩家提交 | 截图 |
| --- | ---: | ---: | ---: | --- |
| 原版资源，无光影 | 10 | 984 | 15,048 | [视角](screenshots/stock-plain-angles.jpg) · [动作](screenshots/stock-plain-actions.jpg) |
| 原版资源，Unbound | 11 | 600 | 19,950 | [视角](screenshots/stock-unbound-angles.jpg) · [动作](screenshots/stock-unbound-actions.jpg) |
| BeLoong 整包，无光影 | 10 | 685 | 11,136 | [视角](screenshots/pack-plain-angles.jpg) · [动作](screenshots/pack-plain-actions.jpg) |
| BeLoong 整包，Unbound | 11 | 368 | 11,916 | [视角](screenshots/pack-unbound-angles.jpg) · [动作](screenshots/pack-unbound-actions.jpg) |

四组客户端共完成 **42 个主用例**，均成功加载翼麒麟并进入世界。未出现旧翼麒麟的 `MagicHUDMixin` 注入失败、DSRO 配置异常、客户端崩溃或 OpenGL 错误。主用例的 GPU 路径持续提交同屏模型，未记录 GPU 回退或纹理读回。首个 `VANILLA` 场景切换后记录到延迟读回。全部用例的采样骨骼数值均有限，两个渲染模式的截图中未发现可稳定复现的模型消失、错位或错误材质。每次测试收尾后 DSRO 的网格和纹理缓存均为 0。 [逐场景和逐龙记录](evidence.json) · [原启动问题 #9](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/9)

## 光影资源重载对照

两组光影测试在重载后仍能同屏绘制八条龙。主用例的短时采样中，重载后骨骼姿态变化比重载前少，因此在精简环境增加 4 个悬停对照，每段观察 140 个游戏 tick。GPU 路径重载后记录到每条龙 **90–92** 个不同姿态，VANILLA 路径记录到 **78–87** 个。两条路径的动画均继续变化，未复现持续冻结。 [重载对照数据](reload-control.json) · [重载截图](screenshots/reload-control.jpg)

精简环境包含用于同屏对照的冰焰龙，日志报告 6 个冰焰龙配方解析失败。BeLoong 整包仍有 GeckoLib 的资源解析报错，此现象也记录在 0.2.4 整包测试中。两套环境中均未重现旧翼麒麟的启动错误。 [动画资源问题历史记录](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/3)

## 完全移除 DSRO 的贴图对照

用户看到的截图包含独立采样的动画。补测用同一场景、视角、配装和固定骨骼姿态，让两套客户端各自渲染；一套的模组目录没有 DSRO JAR，且 NeoForge 已加载模组中没有 `dsbr`，另一套安装原始 0.2.5 正式附件并确认有 GPU 提交。测试驱动相同，分别以原版资源、整包资源和动态生成皮肤采样实际提交的纹理。

12 对截图覆盖 96 次逐龙对照。共比对 **270 对实际渲染使用的纹理**，皮肤、发光和护甲纹理的尺寸、RGBA SHA-256 均一致。缓存生成的护甲资源 ID 和动态皮肤哈希后缀会变化，因此对照按同一只龙和纹理用途匹配内容。在这些场景中没有发现串贴图。 [逐龙纹理与帧差数据](appearance-evidence.json)

| 资源与光影 | 前方不同像素 | 后方不同像素 | 斜上方不同像素 | 对照 |
| --- | ---: | ---: | ---: | --- |
| 原版资源，无光影 | 3 | 2 | 5 | [安装前后与差图](screenshots/stock-plain-appearance.jpg) |
| 动态生成皮肤，无光影 | 3 | 2 | 8 | [安装前后与差图](screenshots/stock-custom-plain-appearance.jpg) |
| 原版资源，Unbound | 445,647 | 491,712 | 499,834 | [安装前后与差图](screenshots/stock-unbound-appearance.jpg) |
| BeLoong 整包，Unbound | 612,592 | 603,026 | 571,139 | [安装前后与差图](screenshots/pack-unbound-appearance.jpg) |

每帧共 921,600 个 RGB 像素。**安装前后未达到严格逐像素一致。** 无光影默认皮肤组各自独立重跑后，同一配置的三帧逐像素一致，两个交叉对照都复现了相同坐标的 3、2、5 像素差异。动态皮肤对照为 3、2、8 像素。结果已登记为 Issue #12。 [Issue #12](https://github.com/wuhanhao456/DragonSurvivalRenderOptimizer/issues/12) · [原始无损 PNG](stock-plain-rgb-pairs.zip) · [差异像素放大](screenshots/repeated-pixel-differences.png)

安装 DSRO 并切至 VANILLA 的额外对照中，前方第一张在远处地形是否已绘制的边界存在像素差异，龙所在区域一致，另外两个视角整帧一致。精简环境开启 Unbound 时，即使两次都完全移除 DSRO，三张截图也有 368,638、459,700、449,503 个不同像素。光影组的整帧差值包含环境和光影变化，不能单独用来判断串贴图。 [无 DSRO 重跑与模式对照](repeat-and-mode-controls.json)

## 复测入口

从仓库使用 Gradle `validationJar` 构建测试驱动。通过 `tools/launch_probe.py` 指定所用 `--pack`、运行时、客户端清单与正式版 `--optimizer-jar`，并加上 `--fullpack --iris --wing-mixed`。光影用例另加 `--shaderpacks --shader ComplementaryUnbound_r5.7.1.zip`。在启动进程的 `JAVA_TOOL_OPTIONS` 加入 `-Ddsro.wingReloadControl=true` 可执行延时重载对照。JSON 中的截图哈希对应游戏原始 PNG，报告附带的是 JPEG 对照图。


贴图对照用 `appearanceValidationJar` 构建可脱离优化器运行的测试驱动，传给启动器的 `--validation-jar`，并设置 `-Ddsro.wingAppearance=true`。未安装组使用 `--no-optimizer`，安装组使用 `--optimizer-jar` 指向正式附件。动态皮肤组增加 `-Ddsro.appearanceDynamicSkins=true`，模式对照增加 `-Ddsro.wingAppearanceUseVanilla=true`。
