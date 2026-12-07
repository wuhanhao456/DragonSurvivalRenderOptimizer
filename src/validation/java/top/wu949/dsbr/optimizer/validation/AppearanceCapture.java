package top.wu949.dsbr.optimizer.validation;

import by.dragonsurvivalteam.dragonsurvival.common.entity.DragonEntity;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryUtil;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.cache.object.BakedGeoModel;

/** Records source textures independently of GL object IDs and fixes animation pose for image comparison. */
public final class AppearanceCapture {
    private static final Pattern TEXTURE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Map<Player, Set<String>> TEXTURES = new IdentityHashMap<>();
    private static final Map<String, Texture> PAYLOADS = new TreeMap<>();

    private record Texture(int width, int height, String rgbaSha256) {}

    private AppearanceCapture() {}

    static void reset() {
        TEXTURES.clear();
        PAYLOADS.clear();
    }

    public static void beforeDraw(GeoAnimatable actor, BakedGeoModel model, RenderType type) {
        if (!MixedWingProbe.appearanceActor(actor)) return;
        var dragon = (DragonEntity) actor;
        if (type != null) {
            var names = TEXTURES.computeIfAbsent(dragon.getPlayer(), player -> new TreeSet<>());
            var resources = TEXTURE.matcher(type.toString());
            while (resources.find()) names.add(resources.group());
        }
        var bones = new ArrayDeque<>(model.topLevelBones());
        while (!bones.isEmpty()) {
            var bone = bones.removeFirst();
            bones.addAll(bone.getChildBones());
            var initial = bone.getInitialSnapshot();
            if (initial == null) continue;
            bone.updateRotation(initial.getRotX(), initial.getRotY(), initial.getRotZ());
            bone.updatePosition(initial.getOffsetX(), initial.getOffsetY(), initial.getOffsetZ());
            bone.updateScale(initial.getScaleX(), initial.getScaleY(), initial.getScaleZ());
        }
    }

    static Map<String, Texture> textures(Player player) {
        var result = new TreeMap<String, Texture>();
        for (String name : TEXTURES.getOrDefault(player, Set.of())) {
            var texture = PAYLOADS.computeIfAbsent(name, AppearanceCapture::read);
            if (texture != null) result.put(name, texture);
        }
        return result;
    }

    private static Texture read(String name) {
        var texture = Minecraft.getInstance().getTextureManager().getTexture(ResourceLocation.parse(name), null);
        if (texture == null) return null;
        int id = texture.getId();
        int width = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_WIDTH);
        int height = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_HEIGHT);
        if (width <= 0 || height <= 0) return null;
        var pixels = MemoryUtil.memAlloc(Math.multiplyExact(Math.multiplyExact(width, height), 4));
        try {
            GL45.glGetTextureImage(id, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(pixels);
            return new Texture(width, height, HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }
}
