package me.luisgamedev.betterhorses.commands;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.language.LanguageManager;
import me.luisgamedev.betterhorses.utils.HorseItemTransaction;
import me.luisgamedev.betterhorses.utils.EmptyHorseItems;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.AnimalTamer;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public class DespawnCommand {
    public static boolean despawnHorseToItem(Player player) {
        BetterHorses plugin = BetterHorses.getInstance();
        if (!HorseItemTransaction.ready(plugin, player)) return true;
        LanguageManager lang = plugin.getLang();
        if (!(player.getVehicle() instanceof AbstractHorse horse) || !HorseItemTransaction.owned(horse)) {
            lang.send(player, "messages.invalid-vehicle");
            return true;
        }
        return capture(player, horse, true);
    }

    /** Called by the protected empty-item right-click interaction. */
    public static boolean captureHorseToItem(Player player, AbstractHorse horse) {
        BetterHorses plugin = BetterHorses.getInstance();
        if (!HorseItemTransaction.ready(plugin, player) || !HorseItemTransaction.owned(horse)
                || !EmptyHorseItems.isEnabled(plugin.getConfig())) return true;
        if (!horse.isTamed()) {
            plugin.getLang().send(player, "messages.empty-horse-item-untamed");
            return true;
        }
        return capture(player, horse, false);
    }

    private static boolean capture(Player player, AbstractHorse horse, boolean mounted) {
        BetterHorses plugin = BetterHorses.getInstance();
        LanguageManager lang = plugin.getLang();
        boolean emptyMode = EmptyHorseItems.isEnabled(plugin.getConfig());
        HorseItemTransaction transaction = emptyMode ? HorseItemTransaction.capture(plugin, player) : null;
        ItemStack empty = transaction == null ? null : transaction.copy();
        if (emptyMode && !BetterHorsesAPI.isEmptyHorseItem(empty)) {
            lang.send(player, "messages.empty-horse-item-required");
            return true;
        }
        if (emptyMode && !horse.isTamed()) {
            lang.send(player, "messages.empty-horse-item-untamed");
            return true;
        }
        SupportedMountType mountType = SupportedMountType.fromEntity(horse)
                .filter(type -> type.isEnabled(plugin.getConfig())).orElse(null);
        if (mountType == null) {
            lang.send(player, "messages.invalid-vehicle");
            return true;
        }
        String mountName = mountType.getDisplayNameTemplate(lang);
        if (!current(plugin, player, horse, mountType, mounted, emptyMode)) return true;
        if (!ownerAllowed(plugin, player, horse)) {
            lang.sendFormatted(player, "messages.not-horse-owner", "%mount%", mountName);
            return true;
        }
        if (!chestAllowed(plugin, horse)) {
            lang.sendFormatted(player, "messages.cant-despawn-chested", "%mount%", mountName);
            return true;
        }

        ItemStack item = BetterHorsesAPI.toItem(horse, player);
        if (!current(plugin, player, horse, mountType, mounted, emptyMode) || !ownerAllowed(plugin, player, horse)) return true;
        if (item == null) {
            lang.send(player, "messages.cant-despawn");
            return true;
        }
        boolean wasLeashed = horse.isLeashed();
        Location location = horse.getLocation().clone();
        if (BetterHorsesAPI.callDespawnEvent(horse, item)) return true;
        if (!current(plugin, player, horse, mountType, mounted, emptyMode) || !ownerAllowed(plugin, player, horse)
                || !chestAllowed(plugin, horse) || !BetterHorsesAPI.isHorseItem(item)) return true;

        HorseItemTransaction.Exchange exchange = null;
        HorseItemTransaction.Delivery delivery = null;
        if (emptyMode) {
            ItemStack filled = EmptyHorseItems.fill(empty, item);
            if (filled != null) exchange = transaction.exchange(filled, false);
        } else delivery = HorseItemTransaction.stage(plugin, player, item);
        if (emptyMode ? exchange == null : delivery == null) {
            if (HorseItemTransaction.ready(plugin, player)) lang.send(player, "messages.cant-despawn");
            return true;
        }
        if (!current(plugin, player, horse, mountType, mounted, emptyMode) || !ownerAllowed(plugin, player, horse)
                || !chestAllowed(plugin, horse) || (exchange != null && !exchange.matches())) {
            if (exchange != null) exchange.rollback();
            if (delivery != null) delivery.rollback();
            return true;
        }
        try {
            horse.remove();
        } catch (RuntimeException failure) {
            if (exchange != null) exchange.rollback();
            if (delivery != null) delivery.rollback();
            throw failure;
        }
        if (HorseItemTransaction.owned(horse) && horse.isValid()) {
            if (exchange != null) exchange.rollback();
            if (delivery != null) delivery.rollback();
            if (HorseItemTransaction.ready(plugin, player)) lang.send(player, "messages.cant-despawn");
            return true;
        }
        if (plugin.getHorseGrowthManager() != null) plugin.getHorseGrowthManager().forget(horse);
        if (plugin.getTraitParticleTask() != null) plugin.getTraitParticleTask().forget(horse);
        if (exchange != null) exchange.commit();
        if (delivery != null) delivery.commit();
        if (wasLeashed && HorseItemTransaction.owned(location)) {
            location.getWorld().dropItemNaturally(location, new ItemStack(Material.LEAD));
        }
        if (HorseItemTransaction.ready(plugin, player)) {
            lang.sendFormatted(player, "messages.horse-despawned", "%mount%", mountName);
        }
        plugin.debugLog("HORSE_DESPAWN", "COMPLETE", true, "Despawned " + mountName + ".");
        return true;
    }

    private static boolean current(BetterHorses plugin, Player player, AbstractHorse horse, SupportedMountType type, boolean mounted, boolean emptyMode) {
        return HorseItemTransaction.ready(plugin, player) && HorseItemTransaction.owned(horse)
                && horse.isValid() && !horse.isDead() && (!mounted || player.getVehicle() == horse)
                && (!emptyMode || horse.isTamed()) && (mounted || horse.isTamed())
                && emptyMode == EmptyHorseItems.isEnabled(plugin.getConfig())
                && player.getWorld() == horse.getWorld() && player.hasPermission("betterhorses.despawn")
                && type.isEnabled(plugin.getConfig());
    }

    private static boolean ownerAllowed(BetterHorses plugin, Player player, AbstractHorse horse) {
        if (EmptyHorseItems.isEnabled(plugin.getConfig())) {
            if (player.hasPermission("betterhorses.bypass")) return true;
            AnimalTamer nativeOwner = horse.getOwner();
            if (nativeOwner != null) return nativeOwner.getUniqueId().equals(player.getUniqueId());
            String storedOwner = horse.getPersistentDataContainer().get(BetterHorseKeys.OWNER, PersistentDataType.STRING);
            // Legacy metadata can retain ownership when a tamed mount has no native owner.
            // A nonblank malformed value is not proof that the mount is ownerless.
            return storedOwner == null || storedOwner.isBlank()
                    || storedOwner.equalsIgnoreCase(player.getUniqueId().toString());
        }
        if (!plugin.getConfig().getBoolean("settings.restrict-mounting-to-owner", false)) return true;
        String owner = horse.getPersistentDataContainer().get(BetterHorseKeys.OWNER, PersistentDataType.STRING);
        if (owner == null || owner.isBlank()) {
            AnimalTamer nativeOwner = horse.getOwner();
            owner = nativeOwner == null ? null : nativeOwner.getUniqueId().toString();
        }
        return owner == null || owner.equals(player.getUniqueId().toString());
    }

    private static boolean chestAllowed(BetterHorses plugin, AbstractHorse horse) {
        return !(horse instanceof ChestedHorse chest) || !chest.isCarryingChest()
                || plugin.getConfig().getBoolean("settings.allow-chested-mount-despawn", false);
    }
}
