package top.wu949.dsbr.optimizer.validation;

import by.dragonsurvivalteam.dragonsurvival.common.capability.DragonStateProvider;
import by.dragonsurvivalteam.dragonsurvival.registry.attachments.MovementData;
import by.dragonsurvivalteam.dragonsurvival.common.entity.DragonEntity;
import by.dragonsurvivalteam.dragonsurvival.network.syncing.SyncComplete;
import by.dragonsurvivalteam.dragonsurvival.registry.dragon.DragonSpecies;
import by.dragonsurvivalteam.dragonsurvival.registry.dragon.body.DragonBody;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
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
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import top.wu949.dsbr.optimizer.OptimizerConfig;
import top.wu949.dsbr.optimizer.RenderOptimizer;
import top.wu949.dsbr.optimizer.compat.OptimizerMixinPlugin;
import top.wu949.dsbr.optimizer.diagnostics.Diagnostics;
import top.wu949.dsbr.optimizer.gpu.GpuDispatcher;
import top.wu949.dsbr.optimizer.texture.TextureCache;

/** Captures the live registry's species and supported NPCs in an isolated offline client. */
@EventBusSubscriber(modid = "dsbr_validation", value = Dist.CLIENT)
public final class FullVisualProbe {
    private static final boolean ACTIVE = Boolean.getBoolean("dsro.visualMatrix");
    private static final double Y = -60;
    private static final List<String> ANGLES = List.of("front", "rear", "left", "right", "high", "low");
    private static final List<String> PLAYER = List.of("first-person", "third-rear", "third-front", "inventory",
            "walk", "sneak", "fly", "swing");
    private static final List<String> NPC = List.of("fly", "walk", "attack", "dance", "stretch");
    private static final List<String> NPC_TYPES = List.of("beloong:mo", "beloong:dihuang_loong", "beloong:white_dragon");
    private static final long DEADLINE = System.nanoTime() + 1_200_000_000_000L;

    private record Subject(String id, String body, boolean npc) {}
    public record View(double x, double y, double z, float yaw, float pitch) {}

    private static final List<Map<String,Object>> rows = new ArrayList<>();
    private static List<Subject> subjects = List.of();
    private static List<String> cases = List.of();
    private static final Set<String> animations = new TreeSet<>();
    private static final Set<String> nonFinite = new TreeSet<>();
    private static final Set<Long> poses = new TreeSet<>();
    private static Path directory;
    private static int subjectIndex, caseIndex, ticks, samples, settleTicks, lastSampleTick = -1;
    private static int npcId = -1;
    private static boolean creating, done;
    private static CompletableFuture<?> setup;
    private static CompletableFuture<Void> action;
    private static CompletableFuture<Void> reload;
    private static ArmorStand camera;
    private static View view;

    public static View view() { return ACTIVE && !done ? view : null; }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (!ACTIVE || done) return;
        var mc = Minecraft.getInstance();
        try {
            if (System.nanoTime() > DEADLINE) throw new IllegalStateException("Visual matrix timed out");
            if (!creating) {
                if (!(mc.screen instanceof TitleScreen)) return;
                if (!mc.gameDirectory.getName().startsWith("dsbr-validation-")) throw new IllegalStateException("Isolated instance required");
                directory = mc.gameDirectory.toPath().resolve("visual-matrix");
                Files.createDirectories(directory);
                GLFW.glfwHideWindow(mc.getWindow().getWindow());
                mc.options.pauseOnLostFocus = false;
                mc.options.renderDistance().set(6);
                mc.options.enableVsync().set(false);
                mc.options.framerateLimit().set(90);
                creating = true;
                mc.createWorldOpenFlows().createFreshLevel("visual-matrix",
                        new LevelSettings("DSRO visual matrix", GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                                new GameRules(), WorldDataConfiguration.DEFAULT), new WorldOptions(2067, false, false),
                        registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                                .value().createWorldDimensions(), new TitleScreen());
                return;
            }
            if (mc.player == null || mc.level == null || mc.getSingleplayerServer() == null) return;
            if (subjects.isEmpty()) {
                subjects = enumerate(mc);
                write("subjects.json", subjects);
                camera = new ArmorStand(mc.level, 0, Y + 2, 8);
                startSubject(mc);
                return;
            }
            if (setup != null) {
                if (!setup.isDone()) return;
                if (subjects.get(subjectIndex).npc()) {
                    if (npcId < 0) npcId = (Integer) setup.join();
                    if (mc.level.getEntity(npcId) == null) {
                        if (++settleTicks > 180) throw new IllegalStateException("NPC did not arrive: " + subjects.get(subjectIndex).id());
                        return;
                    }
                } else {
                    setup.join();
                    var handler = DragonStateProvider.getData(mc.player);
                    var current = subjects.get(subjectIndex);
                    if (!handler.isDragon() || !handler.speciesId().toString().equals(current.id())) return;
                    if (handler.body().unwrapKey().map(key -> key.location().toString()).filter(current.body()::equals).isEmpty()) return;
                }
                if (++settleTicks < (subjectIndex == 0 ? 45 : 12)) return;
                setup = null;
                startCase(mc);
                return;
            }
            if (reload != null) {
                if (!reload.isDone()) return;
                reload.join();
                if (++ticks >= 60) {
                    snapshot(mc, subjects.get(subjectIndex), "after-reload");
                    finish(mc, null);
                }
                return;
            }
            var current = subjects.get(subjectIndex);
            String key = cases.get(caseIndex);
            if (action != null && !action.isDone()) return;
            if (action != null) action.join();
            if (!current.npc()) drivePlayer(mc, key);
            int wait = switch (key) {
                case "walk", "sneak", "fly", "swing", "attack", "dance", "stretch" -> 28;
                case "inventory" -> 17;
                default -> 10;
            };
            if (++ticks < wait || (ticks < 40 && samples == 0 && !key.equals("first-person"))) return;
            snapshot(mc, current, key);
            if (++caseIndex < cases.size()) {
                startCase(mc);
            } else if (subjectIndex + 1 < subjects.size()) {
                subjectIndex++;
                startSubject(mc);
            } else if (Boolean.getBoolean("beloongrender.shaders")) {
                ticks = 0;
                samples = 0;
                lastSampleTick = -1;
                animations.clear();
                nonFinite.clear();
                poses.clear();
                Diagnostics.INSTANCE.reset();
                reload = mc.reloadResourcePacks();
            } else {
                finish(mc, null);
            }
        } catch (Throwable error) {
            finish(mc, error);
        }
    }

    private static List<Subject> enumerate(Minecraft mc) {
        var registry = mc.level.registryAccess().registryOrThrow(DragonSpecies.REGISTRY);
        var subjects = new ArrayList<Subject>();
        registry.entrySet().stream().sorted(Map.Entry.comparingByKey(java.util.Comparator.comparing(key -> key.location().toString())))
                .forEach(entry -> {
                    var species = registry.getHolderOrThrow(entry.getKey());
                    var bodies = DragonBody.getBodiesForSpecies(mc.level.registryAccess(), species).stream()
                            .filter(body -> !body.value().noDragonModelRendering()).toList();
                    if (bodies.isEmpty()) {
                        subjects.add(new Subject(entry.getKey().location().toString(), "", false));
                        return;
                    }
                    var primary = bodies.stream().filter(body -> body.value().isDefault()).findFirst().orElse(bodies.getFirst());
                    subjects.add(new Subject(entry.getKey().location().toString(), primary.unwrapKey().orElseThrow().location().toString(), false));
                    for (var body : bodies) {
                        if (body.equals(primary)) continue;
                        if (!body.value().model().equals(DragonBody.DEFAULT_MODEL) || entry.getKey().location().getPath().equals("cave_dragon"))
                            subjects.add(new Subject(entry.getKey().location().toString(), body.unwrapKey().orElseThrow().location().toString(), false));
                    }
                });
        if (Boolean.getBoolean("dsro.visualRecheck"))
            subjects.removeIf(subject -> !subject.id().equals("dragonsurvival:aether_dragon"));
        NPC_TYPES.forEach(id -> subjects.add(new Subject(id, "", true)));
        return List.copyOf(subjects);
    }

    private static void startSubject(Minecraft mc) throws Exception {
        if (mc.screen != null) mc.setScreen(null);
        mc.gameMode.setLocalMode(GameType.CREATIVE);
        mc.options.hideGui = true;
        mc.player.setShiftKeyDown(false);
        mc.options.keyUp.setDown(false);
        mc.options.keyShift.setDown(false);
        settleTicks = 0;
        var subject = subjects.get(subjectIndex);
        if (!subject.npc() && subject.body().isEmpty()) {
            rows.add(Map.of("subject", subject.id(), "skipped", "No drawable compatible body"));
            write("cases.json", rows);
            if (++subjectIndex < subjects.size()) startSubject(mc);
            else finish(mc, null);
            return;
        }
        int prior = npcId;
        npcId = -1;
        cases = new ArrayList<>();
        cases.add("front-vanilla");
        cases.addAll(ANGLES);
        cases.addAll(subject.npc() ? NPC.stream().filter(key -> !key.equals(subject.id().endsWith(":white_dragon") ? "dance" : "stretch")).toList() : PLAYER);
        caseIndex = 0;
        ticks = 0;
        samples = 0;
        view = null;
        var server = mc.getSingleplayerServer();
        var uuid = mc.player.getUUID();
        setup = CompletableFuture.supplyAsync(() -> {
            var player = server.getPlayerList().getPlayer(uuid);
            var level = player.serverLevel();
            if (prior >= 0 && level.getEntity(prior) != null) level.getEntity(prior).discard();
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            level.setDayTime(6000);
            player.connection.teleport(subject.npc() ? 20 : 0, Y, 0, 0, 0);
            player.getAbilities().mayfly = true;
            player.onUpdateAbilities();
            if (subject.npc()) {
                enableNpcTestVisibility(player);
                var type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(subject.id()));
                if (!(type.create(level) instanceof Mob mob)) throw new IllegalStateException("Missing NPC " + subject.id());
                mob.setNoAi(true);
                mob.setNoGravity(true);
                mob.moveTo(0, Y, 0, 0, 0);
                if (!level.addFreshEntity(mob)) throw new IllegalStateException("NPC spawn rejected " + subject.id());
                return mob.getId();
            }
            configurePlayer(player, subject);
            return -1;
        }, server);
    }

    /** Core normally hides narrative anchors. Use its existing local operator view in this fixture. */
    private static void enableNpcTestVisibility(ServerPlayer player) {
        try {
            var debug = Class.forName("com.zonlong.beloong.entity.NpcDebugView");
            if (!(boolean) debug.getMethod("isOn", ServerPlayer.class).invoke(null, player))
                debug.getMethod("toggle", ServerPlayer.class).invoke(null, player);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Failed to enable local NPC test visibility", error);
        }
    }

    private static void configurePlayer(ServerPlayer player, Subject subject) {
        var registries = player.registryAccess();
        var species = registries.registryOrThrow(DragonSpecies.REGISTRY).getHolderOrThrow(
                ResourceKey.create(DragonSpecies.REGISTRY, ResourceLocation.parse(subject.id())));
        var body = registries.registryOrThrow(DragonBody.REGISTRY).getHolderOrThrow(
                ResourceKey.create(DragonBody.REGISTRY, ResourceLocation.parse(subject.body())));
        var handler = DragonStateProvider.getData(player);
        handler.setSpecies(player, species);
        handler.setBody(player, body);
        double growth = Math.max(40, species.value().getStartingGrowth(registries));
        handler.setDesiredGrowth(player, growth);
        handler.setGrowth(player, growth);
        handler.isGrowthStopped = true;
        handler.refreshSkinPresetForSpecies(species, body);
        handler.getCurrentSkinPreset().setAllStagesToUseDefaultSkin(true);
        handler.getSkinData().blankSkin = false;
        handler.recompileCurrentSkin();
        player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.LEATHER_CHESTPLATE));
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        SyncComplete.handleDragonSync(player, false);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new SyncComplete(player.getId(), handler.serializeNBT(registries)));
    }

    private static void startCase(Minecraft mc) throws Exception {
        if (mc.screen != null) mc.setScreen(null);
        String key = cases.get(caseIndex);
        var subject = subjects.get(subjectIndex);
        if (key.equals("front-vanilla")) OptimizerConfig.MODE.set(OptimizerConfig.Mode.VANILLA);
        else OptimizerConfig.MODE.set(OptimizerConfig.Mode.GPU);
        ticks = 0;
        samples = 0;
        lastSampleTick = -1;
        animations.clear();
        nonFinite.clear();
        poses.clear();
        Diagnostics.INSTANCE.reset();
        action = null;
        view = null;
        if (!subject.npc() && List.of("first-person", "third-rear", "third-front", "inventory").contains(key)) {
            mc.setCameraEntity(mc.player);
            mc.options.setCameraType(switch (key) {
                case "third-rear" -> CameraType.THIRD_PERSON_BACK;
                case "third-front", "inventory" -> CameraType.THIRD_PERSON_FRONT;
                default -> CameraType.FIRST_PERSON;
            });
            mc.options.hideGui = false;
            if (key.equals("inventory")) {
                mc.gameMode.setLocalMode(GameType.SURVIVAL);
                mc.setScreen(new InventoryScreen(mc.player));
            }
        } else {
            mc.gameMode.setLocalMode(GameType.CREATIVE);
            mc.setCameraEntity(camera);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.hideGui = true;
            double radius = subject.npc() ? 8 : 9;
            Vec3 offset = switch (key) {
                case "rear" -> new Vec3(0, 2.8, -radius);
                case "left" -> new Vec3(-radius, 2.6, 0);
                case "right" -> new Vec3(radius, 2.6, 0);
                case "high" -> new Vec3(2, 8, 6);
                case "low" -> new Vec3(1, .35, radius);
                default -> new Vec3(0, 2.8, radius);
            };
            double targetY = 1.4;
            double positionX = 0, positionY = Y, positionZ = 0;
            if (!subject.npc()) {
                positionX = mc.player.getX();
                positionY = mc.player.getY();
                positionZ = mc.player.getZ();
                targetY = Math.max(1.2, mc.player.getBbHeight() * .6);
            }
            Vec3 delta = new Vec3(-offset.x, targetY - offset.y, -offset.z);
            view = new View(positionX+offset.x, positionY+offset.y, positionZ+offset.z,
                    (float) Math.toDegrees(Math.atan2(-delta.x, delta.z)),
                    (float) Math.toDegrees(Math.atan2(-delta.y, Math.hypot(delta.x, delta.z))));
        }
        if (subject.npc()) setNpcAction(mc, key);
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static void setNpcAction(Minecraft mc, String key) throws Exception {
        if (!NPC.contains(key)) return;
        var state = Class.forName("com.zonlong.beloong.entity.NpcState");
        var mode = Enum.valueOf((Class) state, key.equals("fly") ? "FLYING" : "IDLE");
        var server = mc.getSingleplayerServer();
        var uuid = mc.player.getUUID();
        int id = npcId;
        action = CompletableFuture.runAsync(() -> {
            var npc = server.getPlayerList().getPlayer(uuid).serverLevel().getEntity(id);
            if (npc == null) throw new IllegalStateException("NPC unloaded");
            try {
                npc.getClass().getMethod("clearEmote").invoke(npc);
                npc.getClass().getMethod("setState",state).invoke(npc,mode);
                if (!key.equals("fly")) npc.getClass().getMethod("setEmote",String.class).invoke(npc,key);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        },server);
    }

    private static void drivePlayer(Minecraft mc, String key) {
        var p = mc.player;
        p.getAbilities().flying = key.equals("fly");
        boolean moving = key.equals("walk") || key.equals("fly") || key.equals("sneak");
        mc.options.keyUp.setDown(moving);
        mc.options.keyShift.setDown(key.equals("sneak"));
        if (moving && view != null) {
            double eye = Math.max(1.2, p.getBbHeight() * .6);
            view = new View(p.getX(), p.getY() + 2.8, p.getZ() + 9, 180,
                    (float) Math.toDegrees(Math.atan2(2.8 - eye, 9)));
        }
        if (key.equals("swing") && (ticks == 1 || ticks == 16)) p.swing(InteractionHand.MAIN_HAND);
        var movement = MovementData.getData(p);
        movement.set(0,0,0,moving ? new Vec3(.22,0,0) : Vec3.ZERO);
        movement.setDesiredMoveVec(moving ? new Vec3(1,0,0) : Vec3.ZERO);
        p.fallDistance = 0;
    }

    public static void sample(GeoAnimatable actor, BakedGeoModel model) {
        if (!ACTIVE || done || setup != null || ticks < 1 || subjectIndex >= subjects.size() || ticks == lastSampleTick) return;
        var mc = Minecraft.getInstance();
        var subject = subjects.get(subjectIndex);
        if (subject.npc()) {
            if (!(actor instanceof Mob mob) || mob.getId() != npcId) return;
        } else if (!(actor instanceof DragonEntity dragon) || dragon.getPlayer() != mc.player) return;
        lastSampleTick = ticks;
        samples++;
        long hash = 1;
        var pending = new ArrayDeque<>(model.topLevelBones());
        while (!pending.isEmpty()) {
            var bone = pending.removeFirst();
            pending.addAll(bone.getChildBones());
            for (float f : new float[]{bone.getRotX(),bone.getRotY(),bone.getRotZ(),bone.getPosX(),bone.getPosY(),bone.getPosZ(),
                    bone.getScaleX(),bone.getScaleY(),bone.getScaleZ()}) {
                if (!Float.isFinite(f)) nonFinite.add(bone.getName());
                hash = 31*hash + Float.floatToIntBits(f);
            }
        }
        poses.add(hash);
        int entityId = actor instanceof net.minecraft.world.entity.Entity entity ? entity.getId() : -1;
        if (actor instanceof GeoEntity geo && entityId >= 0) {
            geo.getAnimatableInstanceCache().getManagerForId(entityId).getAnimationControllers().forEach((name, controller) -> {
                if (controller.getCurrentAnimation() != null) animations.add(controller.getCurrentAnimation().animation().name());
            });
        }
    }

    private static void snapshot(Minecraft mc, Subject subject, String key) throws Exception {
        String file = String.format(java.util.Locale.ROOT,"%02d-%s-%s.png",subjectIndex,subject.id().replace(':','-'),key);
        try (var screenshot = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            screenshot.writeToFile(directory.resolve(file));
        }
        var stats = Diagnostics.INSTANCE.snapshot();
        var totals = (Map<?,?>)stats.get("totals");
        var row = new LinkedHashMap<String,Object>();
        row.put("subject",subject.id()); row.put("body",subject.body()); row.put("npc",subject.npc());
        row.put("case",key); row.put("mode",OptimizerConfig.MODE.get().name());
        row.put("camera",mc.gameRenderer.getMainCamera().getPosition().toString()); row.put("view",mc.options.getCameraType().name());
        row.put("capture",file); row.put("sampledTicks",samples); row.put("poseVariants",poses.size());
        row.put("animations",List.copyOf(animations)); row.put("nonFiniteBones",List.copyOf(nonFinite));
        row.put("passes",totals.entrySet().stream().filter(e -> List.of("PLAYER_GPU_PASS","NPC_GPU_PASS","GUI_CPU_PASS",
                "GPU_PASS","CPU_FALLBACK","PLAYER_CPU_FALLBACK","NPC_CPU_FALLBACK","READBACK").contains(e.getKey()))
                .collect(java.util.stream.Collectors.toMap(e -> e.getKey().toString(), Map.Entry::getValue)));
        row.put("fallbacks",stats.get("fallbacks")); rows.add(row);
        write("cases.json",rows);
    }

    private static void write(String name, Object data) throws Exception {
        Files.writeString(directory.resolve(name),new GsonBuilder().setPrettyPrinting().create().toJson(data));
    }

    private static void finish(Minecraft mc, Throwable error) {
        done = true;
        view = null;
        try {
            RenderOptimizer.clear();
            var result = new LinkedHashMap<String,Object>();
            result.put("completed",error == null);
            result.put("error",error == null ? null : error.toString());
            result.put("cases",rows.size());
            result.put("species",subjects.stream().filter(s -> !s.npc()).map(Subject::id).distinct().count());
            result.put("npcTypes",subjects.stream().filter(Subject::npc).map(Subject::id).toList());
            result.put("compatibility",OptimizerMixinPlugin.status);
            result.put("meshBytesAfterClear",GpuDispatcher.bytes());
            result.put("textureBytesAfterClear",TextureCache.bytes());
            if (directory != null) write("result.json",result);
        } catch (Exception failure) { RenderOptimizer.LOGGER.error("Visual evidence could not be saved",failure); }
        if (error != null) RenderOptimizer.LOGGER.error("Visual matrix stopped",error);
        mc.stop();
    }
}
