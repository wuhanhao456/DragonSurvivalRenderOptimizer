package top.wu949.dsbr.optimizer.validation;

import by.dragonsurvivalteam.dragonsurvival.common.capability.DragonStateProvider;
import by.dragonsurvivalteam.dragonsurvival.network.syncing.SyncComplete;
import by.dragonsurvivalteam.dragonsurvival.registry.dragon.DragonSpecies;
import by.dragonsurvivalteam.dragonsurvival.registry.dragon.body.DragonBody;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

final class ProbeDragonPlayer {
    private ProbeDragonPlayer() {}

    static void configurePlayer(ServerPlayer player, ResourceLocation speciesId, ResourceLocation bodyId, boolean stockSkin) {
        var registries = player.registryAccess();
        var species = registries.registryOrThrow(DragonSpecies.REGISTRY).getHolderOrThrow(
                ResourceKey.create(DragonSpecies.REGISTRY, speciesId));
        var body = registries.registryOrThrow(DragonBody.REGISTRY).getHolderOrThrow(
                ResourceKey.create(DragonBody.REGISTRY, bodyId));
        var handler = DragonStateProvider.getData(player);
        handler.setSpecies(player, species);
        handler.setBody(player, body);
        double growth = Math.max(40, species.value().getStartingGrowth(registries));
        handler.setDesiredGrowth(player, growth);
        handler.setGrowth(player, growth);
        handler.isGrowthStopped = true;
        handler.refreshSkinPresetForSpecies(species, body);
        handler.getCurrentSkinPreset().setAllStagesToUseDefaultSkin(stockSkin);
        handler.getSkinData().blankSkin = false;
        handler.recompileCurrentSkin();
        player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.LEATHER_CHESTPLATE));
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        SyncComplete.handleDragonSync(player, false);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new SyncComplete(player.getId(), handler.serializeNBT(registries)));
    }

}
