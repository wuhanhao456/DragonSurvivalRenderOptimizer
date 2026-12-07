package top.wu949.dsbr.optimizer.validation;

import by.dragonsurvivalteam.dragonsurvival.common.capability.DragonStateProvider;
import by.dragonsurvivalteam.dragonsurvival.common.entity.DragonEntity;
import by.dragonsurvivalteam.dragonsurvival.registry.attachments.MovementData;
import by.dragonsurvivalteam.dragonsurvival.registry.dragon.DragonSpecies;
import by.dragonsurvivalteam.dragonsurvival.registry.dragon.body.DragonBody;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.glfw.GLFW;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.cache.object.BakedGeoModel;

/** Keep Wing Kirin and six additional dragon species in one offline client's draw list. */
@EventBusSubscriber(modid = "dsbr_validation", value = Dist.CLIENT)
public final class MixedWingProbe {
    private static final org.slf4j.Logger LOG = com.mojang.logging.LogUtils.getLogger();
    private static final boolean APPEARANCE = Boolean.getBoolean("dsro.wingAppearance");
    private static final boolean OPTIMIZER = net.neoforged.fml.ModList.get().isLoaded("dsbr");
    private static final List<String> APPEARANCE_SCENES = List.of("front", "rear", "oblique");
    private static final boolean ACTIVE = Boolean.getBoolean("dsro.wingMixed");
    private static final boolean RELOAD_CONTROL = Boolean.getBoolean("dsro.wingReloadControl");
    private static final boolean SHADERS = Boolean.getBoolean("beloongrender.shaders");
    private static final double Y = -60;
    private static final long DEADLINE = System.nanoTime() + 780_000_000_000L;
    private static final List<ResourceLocation> SPECIES = List.of(
            "dragonsurvival:cave_dragon", "dragonsurvival:sea_dragon", "dragonsurvival:forest_dragon",
            "dragonsurvival:tundra_dragon", "dragonsurvival:frostfire_dragon", "star_dragon:star_dragon",
            "dragonsurvival:wing_kirin", "dragonsurvival:wing_kirin").stream().map(ResourceLocation::parse).toList();
    private static final List<Vec3> POSITIONS = List.of(
            new Vec3(-8.8, Y, 2.4), new Vec3(8.8, Y, 2.4), new Vec3(-6.3, Y, -3.2),
            new Vec3(-2.2, Y, -4.7), new Vec3(2.5, Y, -4.7), new Vec3(4.6, Y, 4.2),
            new Vec3(7.5, Y, -3.7), new Vec3(-3.8, Y, 4.2));
    private static final List<String> SCENES = List.of("front", "rear", "oblique", "ground-actions", "flight-actions");
    private static final List<String> RELOAD_SCENES = List.of(
            "gpu-before-reload", "gpu-after-reload", "vanilla-before-reload", "vanilla-after-reload");
    private enum PathMode { VANILLA, GPU, UNINSTALLED }
    private static final PathMode[] MODES = {PathMode.VANILLA, PathMode.GPU};
    private static PathMode currentMode;

    public record View(double x, double y, double z, float yaw, float pitch) {}

    private record Template(ResourceLocation species, ResourceLocation body, CompoundTag state, float scale) {}

    private static final class ActorCapture {
        int sampledTick = -1;
        int ticks;
        final Set<Long> poses = new HashSet<>();
        final Set<String> animations = new TreeSet<>();
        final Set<String> nonFinite = new TreeSet<>();
    }

    private static final List<Template> templates = new ArrayList<>();
    private static final List<Player> actors = new ArrayList<>();
    private static final Map<Player, ActorCapture> captures = new IdentityHashMap<>();
    private static final Set<Player> drawnThisFrame = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private static final List<Map<String,Object>> rows = new ArrayList<>();
    private static boolean creating, done;
    private static int templateAge, phase, ticks, completeFrames, capturedFrames;
    private static CompletableFuture<ResourceLocation> templateSetup;
    private static CompletableFuture<Void> reload;
    private static Path directory;
    private static View view;

    private MixedWingProbe() {}

    public static View view() {
        return ACTIVE && !done ? view : null;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (!ACTIVE || done) return;
        var mc = Minecraft.getInstance();
        try {
            if (System.nanoTime() > DEADLINE) throw new IllegalStateException("Mixed dragon test timed out");
            if (!creating) {
                if (!(mc.screen instanceof TitleScreen)) return;
                if (!mc.gameDirectory.getName().startsWith("dsbr-validation-")) throw new IllegalStateException("Isolated instance required");
                directory = mc.gameDirectory.toPath().resolve("wing-mixed");
                Files.createDirectories(directory);
                GLFW.glfwHideWindow(mc.getWindow().getWindow());
                mc.options.pauseOnLostFocus = false;
                mc.options.enableVsync().set(false);
                mc.options.framerateLimit().set(90);
                mc.options.renderDistance().set(6);
                mc.options.fov().set(45);
                if (APPEARANCE) {
                    mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
                    mc.options.bobView().set(false);
                    mc.options.entityShadows().set(false);
                }
                creating = true;
                if (Boolean.getBoolean("beloongrender.fixtureWorld")) {
                    mc.createWorldOpenFlows().openWorld("multi-render-validation", () -> {
                        throw new IllegalStateException("Fixture world failed to open");
                    });
                } else {
                    mc.createWorldOpenFlows().createFreshLevel("wing-mixed", new LevelSettings("DSRO mixed dragon test",
                            GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                            new WorldOptions(2067, false, false), registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), new TitleScreen());
                }
                return;
            }
            if (mc.level == null || mc.player == null || mc.getSingleplayerServer() == null) return;
            if (actors.isEmpty()) {
                prepareActors(mc);
                return;
            }
            if (reload != null) {
                if (!reload.isDone()) return;
                reload.join();
                reload = null;
                startScene(mc);
            }
            String scene = scene();
            for (int i = 0; i < actors.size(); i++) drive(actors.get(i), i, action(scene, i));
            int targetTicks = RELOAD_CONTROL ? 140 : scene.equals("after-reload") ? 50 : 34;
            if (++ticks < targetTicks || (completeFrames < 5 && ticks < 80)) return;
            snapshot(mc, scene);
            phase++;
            if (APPEARANCE) {
                if (phase >= APPEARANCE_SCENES.size()) finish(mc, null);
                else startScene(mc);
            } else if (RELOAD_CONTROL) {
                if (phase >= RELOAD_SCENES.size()) finish(mc, null);
                else if (phase % 2 == 1) reload = mc.reloadResourcePacks();
                else startScene(mc);
            } else if (phase < SCENES.size() * MODES.length) {
                startScene(mc);
            } else if (SHADERS && phase == SCENES.size() * MODES.length) {
                reload = mc.reloadResourcePacks();
            } else {
                finish(mc, null);
            }
        } catch (Throwable failure) {
            finish(mc, failure);
        }
    }

    private static void prepareActors(Minecraft mc) {
        if (templates.size() == SPECIES.size()) {
            spawn(mc);
            startScene(mc);
            return;
        }
        int index = templates.size();
        ResourceLocation speciesId = SPECIES.get(index);
        if (templateSetup == null) {
            if (mc.screen != null) mc.setScreen(null);
            var server = mc.getSingleplayerServer();
            var uuid = mc.player.getUUID();
            templateAge = 0;
            templateSetup = CompletableFuture.supplyAsync(() -> {
                var player = server.getPlayerList().getPlayer(uuid);
                var level = player.serverLevel();
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                level.setDayTime(6000);
                player.connection.teleport(-3.8, Y, 4.2, 0, 0);
                var registries = player.registryAccess();
                var species = registries.registryOrThrow(DragonSpecies.REGISTRY)
                        .getHolderOrThrow(ResourceKey.create(DragonSpecies.REGISTRY, speciesId));
                var bodies = DragonBody.getBodiesForSpecies(registries, species).stream()
                        .filter(body -> !body.value().noDragonModelRendering()).toList();
                var body = bodies.stream().filter(holder -> holder.value().isDefault()).findFirst().orElseGet(bodies::getFirst);
                if (speciesId.getPath().equals("wing_kirin")) {
                    String path = index == SPECIES.size() - 1 ? "center" : "east";
                    body = bodies.stream().filter(holder -> holder.unwrapKey().orElseThrow().location().getPath().equals(path))
                            .findFirst().orElseThrow(() -> new IllegalStateException("Wing Kirin body not offered: " + path));
                }
                var bodyId = body.unwrapKey().orElseThrow().location();
                ProbeDragonPlayer.configurePlayer(player, speciesId, bodyId, !Boolean.getBoolean("dsro.appearanceDynamicSkins"));
                return bodyId;
            }, server);
            return;
        }
        if (!templateSetup.isDone()) return;
        var bodyId = templateSetup.join();
        var handler = DragonStateProvider.getData(mc.player);
        if (++templateAge > 140) throw new IllegalStateException("Species did not sync: " + speciesId);
        if (templateAge < 18 || !handler.isDragon() || !handler.speciesId().equals(speciesId)
                || !handler.body().unwrapKey().map(key -> key.location().equals(bodyId)).orElse(false)) return;
        templates.add(new Template(speciesId, bodyId, handler.serializeNBT(mc.player.registryAccess()), mc.player.getScale()));
        templateSetup = null;
    }

    private static void spawn(Minecraft mc) {
        for (int i = 0; i < templates.size() - 1; i++) {
            var template = templates.get(i);
            String name = "MixedDragon" + (i + 1);
            var actor = new RemotePlayer(mc.level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), name));
            DragonStateProvider.getData(actor).deserializeNBT(actor.registryAccess(), template.state().copy());
            actor.getAttribute(Attributes.SCALE).setBaseValue(template.scale());
            actor.refreshDimensions();
            actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.LEATHER_CHESTPLATE));
            actor.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            mc.level.addEntity(actor);
            actors.add(actor);
        }
        actors.add(mc.player);
        var camera = new ArmorStand(mc.level, 0, Y + 4, 20);
        mc.setCameraEntity(camera);
        mc.options.setCameraType(CameraType.FIRST_PERSON);
    }

    private static String scene() {
        if (APPEARANCE) return APPEARANCE_SCENES.get(phase);
        if (RELOAD_CONTROL) return RELOAD_SCENES.get(phase);
        return phase / MODES.length < SCENES.size() ? SCENES.get(phase / MODES.length) : "after-reload";
    }

    private static void startScene(Minecraft mc) {
        String scene = scene();
        if (APPEARANCE) {
            if (!OPTIMIZER) currentMode = PathMode.UNINSTALLED;
            else currentMode = Boolean.getBoolean("dsro.wingAppearanceUseVanilla") ? PathMode.VANILLA : PathMode.GPU;
        }
        else if (RELOAD_CONTROL) currentMode = phase < 2 ? PathMode.GPU : PathMode.VANILLA;
        else currentMode = phase >= SCENES.size() * MODES.length ? PathMode.GPU : MODES[phase % MODES.length];
        if (OPTIMIZER) MixedWingOptimizer.setMode(currentMode.name());
        AppearanceCapture.reset();
        mc.options.hideGui = !scene.equals("ground-actions");
        Vec3 eye = switch (scene) {
            case "rear" -> new Vec3(0, Y + 7, -21);
            case "oblique" -> new Vec3(-13, Y + 11, 18);
            case "flight-actions", "gpu-before-reload", "gpu-after-reload", "vanilla-before-reload", "vanilla-after-reload" -> new Vec3(0, Y + 8, 24);
            default -> new Vec3(0, Y + 6, 21);
        };
        Vec3 target = new Vec3(0, Y + 2.0, 0);
        Vec3 sight = target.subtract(eye);
        view = new View(eye.x, eye.y, eye.z,
                (float) Math.toDegrees(Math.atan2(-sight.x, sight.z)),
                (float) Math.toDegrees(Math.atan2(-sight.y, Math.hypot(sight.x, sight.z))));
        ticks = 0;
        completeFrames = 0;
        capturedFrames = 0;
        captures.clear();
        actors.forEach(actor -> captures.put(actor, new ActorCapture()));
        if (OPTIMIZER) MixedWingOptimizer.reset();
        LOG.info("Mixed dragon scene {} using {}", scene, currentMode);
    }

    private static String action(String scene, int index) {
        return switch (scene) {
            case "ground-actions" -> switch (index) {
                case 0, 3, 7 -> "walk";
                case 1 -> "sneak";
                case 4, 6 -> "swing";
                default -> "idle";
            };
            case "flight-actions", "gpu-before-reload", "gpu-after-reload", "vanilla-before-reload", "vanilla-after-reload" -> index == 0 || index == 3 || index >= 5 ? "fly" : "idle";
            default -> "idle";
        };
    }

    private static void drive(Player actor, int index, String action) {
        var anchor = POSITIONS.get(index);
        boolean flying = action.equals("fly");
        boolean walking = action.equals("walk") || action.equals("sneak");
        double step = walking ? Math.sin(ticks * .15) * .75 : 0;
        double height = flying ? 3.2 + Math.sin(ticks * .12) * .45 : 0;
        float yaw = walking || flying ? (index % 2 == 0 ? 34 : -34) : 0;
        actor.moveTo(anchor.x + step, Y + height, anchor.z, yaw, 0);
        actor.setOldPosAndRot();
        actor.setYBodyRot(yaw);
        actor.setYHeadRot(yaw);
        if (APPEARANCE) { actor.yHeadRotO = yaw; actor.yBodyRotO = yaw; }
        actor.setNoGravity(true);
        actor.getAbilities().flying = flying;
        actor.setOnGround(!flying);
        actor.walkAnimation.update(walking ? .55F : 0F, .6F);
        actor.setShiftKeyDown(action.equals("sneak"));
        if (action.equals("swing") && (ticks == 5 || ticks == 21)) actor.swing(InteractionHand.MAIN_HAND);
        var movement = MovementData.getData(actor);
        movement.set(yaw, 0, 0, walking || flying ? new Vec3(.22, 0, .13) : Vec3.ZERO);
        movement.setDesiredMoveVec(walking || flying ? new Vec3(1, 0, .6) : Vec3.ZERO);
        actor.setDeltaMovement(walking ? new Vec3(.18, 0, .13) : Vec3.ZERO);
        actor.fallDistance = 0;
    }

    private static boolean measuring() {
        return ACTIVE && !done && view != null && reload == null && ticks >= 3;
    }

    @SubscribeEvent
    public static void beginFrame(RenderFrameEvent.Pre event) {
        if (measuring()) drawnThisFrame.clear();
    }

    @SubscribeEvent
    public static void endFrame(RenderFrameEvent.Post event) {
        if (!measuring()) return;
        capturedFrames++;
        if (drawnThisFrame.size() == SPECIES.size()) completeFrames++;
    }

    public static boolean appearanceActor(GeoAnimatable actor) {
        return APPEARANCE && measuring() && actor instanceof DragonEntity dragon && captures.containsKey(dragon.getPlayer());
    }

    public static void sample(GeoAnimatable actor, BakedGeoModel model) {
        if (!measuring() || !(actor instanceof DragonEntity dragon)) return;
        var player = dragon.getPlayer();
        var capture = captures.get(player);
        if (capture == null) return;
        drawnThisFrame.add(player);
        if (capture.sampledTick == ticks) return;
        capture.sampledTick = ticks;
        capture.ticks++;
        long pose = 1;
        var bones = new ArrayDeque<>(model.topLevelBones());
        while (!bones.isEmpty()) {
            var bone = bones.removeFirst();
            bones.addAll(bone.getChildBones());
            for (float value : new float[]{bone.getRotX(), bone.getRotY(), bone.getRotZ(), bone.getPosX(), bone.getPosY(),
                    bone.getPosZ(), bone.getScaleX(), bone.getScaleY(), bone.getScaleZ()}) {
                if (!Float.isFinite(value)) capture.nonFinite.add(bone.getName());
                pose = 31 * pose + Float.floatToIntBits(value);
            }
        }
        capture.poses.add(pose);
        dragon.getAnimatableInstanceCache().getManagerForId(dragon.getId()).getAnimationControllers().forEach((name, controller) -> {
            if (controller.getCurrentAnimation() != null) capture.animations.add(controller.getCurrentAnimation().animation().name());
        });
    }

    private static void snapshot(Minecraft mc, String scene) throws Exception {
        var mode = currentMode;
        var diagnostics = OPTIMIZER ? MixedWingOptimizer.snapshot() : Map.of();
        var totals = diagnostics.get("totals") instanceof Map<?,?> values ? values : Map.of();
        String captureFile = scene + "-" + mode.name().toLowerCase(java.util.Locale.ROOT) + ".png";
        try (var screenshot = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            screenshot.writeToFile(directory.resolve(captureFile));
        }
        var members = new ArrayList<Map<String,Object>>();
        for (int i = 0; i < actors.size(); i++) {
            var actor = actors.get(i);
            var pose = captures.get(actor);
            var handler = DragonStateProvider.getData(actor);
            var member = new LinkedHashMap<String,Object>();
            member.put("species", handler.speciesId().toString());
            member.put("body", handler.body().unwrapKey().orElseThrow().location().toString());
            member.put("localPlayer", actor == mc.player);
            member.put("action", action(scene, i));
            member.put("ticks", pose.ticks);
            member.put("poses", pose.poses.size());
            member.put("animations", pose.animations);
            member.put("nonFiniteBones", pose.nonFinite);
            if (APPEARANCE) member.put("textures", AppearanceCapture.textures(actor));
            members.add(member);
        }
        var row = new LinkedHashMap<String,Object>();
        row.put("scene", scene);
        row.put("mode", mode);
        row.put("screenshot", captureFile);
        row.put("completeFrames", completeFrames);
        row.put("capturedFrames", capturedFrames);
        row.put("camera", mc.gameRenderer.getMainCamera().getPosition().toString());
        row.put("frameSamples", diagnostics.get("frameSamples"));
        row.put("playerGpuPass", totals.get("PLAYER_GPU_PASS"));
        row.put("readback", totals.get("READBACK"));
        row.put("cpuFallback", totals.get("CPU_FALLBACK"));
        row.put("fallbacks", diagnostics.get("fallbacks"));
        row.put("actors", members);
        if (SHADERS) {
            var iris = Class.forName("net.irisshaders.iris.Iris");
            if (!(boolean) iris.getMethod("isPackInUseQuick").invoke(null)) throw new IllegalStateException("Iris shader inactive");
            row.put("shader", iris.getMethod("getCurrentPackName").invoke(null));
        }
        rows.add(row);
        write("cases.json", rows);
    }

    private static void write(String name, Object data) throws Exception {
        Files.writeString(directory.resolve(name), new GsonBuilder().setPrettyPrinting().create().toJson(data));
    }

    private static void finish(Minecraft mc, Throwable failure) {
        done = true;
        try {
            if (OPTIMIZER) MixedWingOptimizer.clear();
            var result = new LinkedHashMap<String,Object>();
            result.put("completed", failure == null);
            result.put("error", failure == null ? null : failure.toString());
            result.put("cases", rows.size());
            result.put("dsroInstalled", OPTIMIZER);
            result.put("compatibility", OPTIMIZER ? MixedWingOptimizer.status() : "dsbr absent from loaded mods");
            result.put("meshBytesAfterClear", OPTIMIZER ? MixedWingOptimizer.meshBytes() : 0);
            result.put("textureBytesAfterClear", OPTIMIZER ? MixedWingOptimizer.textureBytes() : 0);
            if (directory != null) write("result.json", result);
        } catch (Exception error) {
            LOG.error("Could not save mixed dragon test", error);
        }
        if (failure != null) LOG.error("Mixed dragon test stopped", failure);
        mc.stop();
    }
}
