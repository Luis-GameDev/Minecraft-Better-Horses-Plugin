package me.luisgamedev.betterhorses.utils;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.language.LanguageManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Explicit empty-container state; a renamed vanilla item is never a horse container. */
public final class EmptyHorseItems {
    private EmptyHorseItems() { }

    public static boolean isEnabled(FileConfiguration config) {
        return config.getBoolean("empty-horse-items.enabled", false);
    }

    public static boolean hasEmptyMarker(@Nullable ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(BetterHorseKeys.EMPTY_HORSE_ITEM, PersistentDataType.BYTE);
    }

    public static boolean isEmpty(@Nullable ItemStack item) {
        if (item == null || item.getAmount() < 1 || !hasEmptyMarker(item)) return false;
        PersistentDataContainer data = item.getItemMeta().getPersistentDataContainer();
        if (!Byte.valueOf((byte) 1).equals(data.get(BetterHorseKeys.EMPTY_HORSE_ITEM, PersistentDataType.BYTE))) return false;
        String namespace = BetterHorseKeys.EMPTY_HORSE_ITEM.getNamespace();
        for (NamespacedKey key : data.getKeys()) {
            if (key.getNamespace().equals(namespace) && !key.equals(BetterHorseKeys.EMPTY_HORSE_ITEM)
                    && !key.getKey().startsWith("texture_")) return false;
        }
        return true;
    }

    /** Null when disabled or when formatting callbacks invalidate the player's context. */
    public static @Nullable ItemStack create(@Nullable Player player) {
        BetterHorses plugin = BetterHorses.getInstance();
        if (!canFormat(plugin, player)) return null;
        Material material = Material.getMaterial(plugin.getConfig().getString("settings.horse-item", "SADDLE").toUpperCase(Locale.ROOT));
        if (material == null || !material.isItem()) material = Material.SADDLE;
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        meta.getPersistentDataContainer().set(BetterHorseKeys.EMPTY_HORSE_ITEM, PersistentDataType.BYTE, (byte) 1);
        LanguageManager lang = plugin.getLang();
        meta.setDisplayName(lang.getFormattedRaw(player, "messages.empty-horse-item-name"));
        if (!canFormat(plugin, player)) return null;
        List<String> lore = new ArrayList<>();
        FileConfiguration language = lang.getConfig();
        for (String line : language == null ? List.<String>of() : language.getStringList("messages.empty-horse-item-lore")) {
            lore.add(lang.parseToString(player, line));
            if (!canFormat(plugin, player)) return null;
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        BetterHorsesAPI.applyTextureData(item, BetterHorsesAPI.getConfiguredTextureData());
        return canFormat(plugin, player) ? item : null;
    }

    private static boolean canFormat(BetterHorses plugin, @Nullable Player player) {
        return plugin != null && plugin.isEnabled() && isEnabled(plugin.getConfig())
                && (player == null || HorseItemTransaction.ready(plugin, player));
    }

    /** Fill one held unit, preserving unrelated container metadata and copying the horse payload. */
    public static @Nullable ItemStack fill(ItemStack empty, ItemStack filled) {
        if (!isEmpty(empty) || !BetterHorsesAPI.isHorseItem(filled)) return null;
        ItemStack result = empty.clone();
        result.setType(filled.getType());
        result.setAmount(1);
        ItemMeta target = result.getItemMeta();
        ItemMeta source = filled.getItemMeta();
        if (target == null || source == null) return null;
        PersistentDataContainer data = target.getPersistentDataContainer();
        for (NamespacedKey key : List.copyOf(data.getKeys())) {
            if (key.getNamespace().equals(BetterHorseKeys.EMPTY_HORSE_ITEM.getNamespace())) data.remove(key);
        }
        copyData(source.getPersistentDataContainer(), data);
        data.remove(BetterHorseKeys.EMPTY_HORSE_ITEM);
        target.setDisplayName(source.hasDisplayName() ? source.getDisplayName() : null);
        target.setLore(source.getLore());
        result.setItemMeta(target);
        BetterHorsesAPI.applyTextureData(result, BetterHorsesAPI.getTextureData(filled));
        return result;
    }

    /** Fresh state deliberately retains no inventory, stats, owner, traits, or growth clock. */
    public static @Nullable ItemStack empty(ItemStack filled, @Nullable Player player) {
        return BetterHorsesAPI.isHorseItem(filled) ? create(player) : null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void copyData(PersistentDataContainer source, PersistentDataContainer target) {
        PersistentDataType[] types = {PersistentDataType.BYTE, PersistentDataType.SHORT, PersistentDataType.INTEGER,
                PersistentDataType.LONG, PersistentDataType.FLOAT, PersistentDataType.DOUBLE, PersistentDataType.STRING,
                PersistentDataType.BYTE_ARRAY, PersistentDataType.INTEGER_ARRAY, PersistentDataType.LONG_ARRAY,
                PersistentDataType.TAG_CONTAINER, PersistentDataType.TAG_CONTAINER_ARRAY};
        for (NamespacedKey key : source.getKeys()) for (PersistentDataType type : types) {
            if (source.has(key, type)) { target.set(key, type, source.get(key, type)); break; }
        }
    }
}
