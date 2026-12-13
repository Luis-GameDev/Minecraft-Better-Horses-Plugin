package me.luisgamedev.betterhorses.api;

import jdk.jfr.Description;
import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.events.BetterHorseDespawnEvent;
import me.luisgamedev.betterhorses.api.events.BetterHorseSpawnEvent;
import me.luisgamedev.betterhorses.language.LanguageManager;
import me.luisgamedev.betterhorses.traits.TraitRegistry;
import me.luisgamedev.betterhorses.training.TrainingManager;
import me.luisgamedev.betterhorses.utils.AttributeResolver;
import me.luisgamedev.betterhorses.utils.HorseArmorUtils;
import me.luisgamedev.betterhorses.utils.ItemStackSerialization;
import me.luisgamedev.betterhorses.utils.HorseStats;
import me.luisgamedev.betterhorses.utils.MountConfig;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.AnimalTamer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Horse;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.Player;
import org.bukkit.entity.SkeletonHorse;
import org.bukkit.entity.Llama;
import org.bukkit.inventory.LlamaInventory;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.AbstractHorseInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import me.luisgamedev.betterhorses.utils.HorseDataValidator;
import me.luisgamedev.betterhorses.growing.GrowthScale;
import me.luisgamedev.betterhorses.growing.GrowthProgress;
import me.luisgamedev.betterhorses.growing.GrowthState;
import me.luisgamedev.betterhorses.growing.HorseGrowthData;
import me.luisgamedev.betterhorses.growing.HorseGrowthData.Availability;
import me.luisgamedev.betterhorses.growing.HorseSize;
import me.luisgamedev.betterhorses.inspection.HorseInspectionManager;
import me.luisgamedev.betterhorses.utils.NeuteringPolicy;

public class BetterHorsesAPI {

    /** Creates one empty container, or null when the optional feature is disabled. */
    public static @Nullable ItemStack createEmptyHorseItem() { return createEmptyHorseItem(null); }

    /** Formats with the player's PlaceholderAPI context; call on their owning thread. */
    public static @Nullable ItemStack createEmptyHorseItem(@Nullable Player player) {
        return me.luisgamedev.betterhorses.utils.EmptyHorseItems.create(player);
    }

    /** Identifies an empty container independently of the current feature setting. */
    public static boolean isEmptyHorseItem(@Nullable ItemStack item) {
        return me.luisgamedev.betterhorses.utils.EmptyHorseItems.isEmpty(item);
    }


    /** Refresh after a silent placeholder, permission, or player-state change. Safe from any thread. */
    public static void refreshShaders(Player player) {
        BetterHorses plugin = BetterHorses.getInstance();
        if (plugin != null) plugin.refreshShaders(player);
    }

    /** Refresh mounted players after a PDC change; call on the mount's owning thread. */
    public static void refreshMountShaders(Entity mount) {
        BetterHorses plugin = BetterHorses.getInstance();
        if (plugin != null) plugin.refreshMountShaders(mount);
    }

    @Description("Creates a horseitem and either returns the ItemStack or directly puts it into the provided Inventory")
    public static ItemStack createHorseItem(@Nonnull double health, @Nonnull double speed, @Nonnull double jump, @Nonnull String gender, @Nullable String name, @Nullable Player owner, @Nullable Inventory targetInventory, @Nullable boolean dropIfFull, @Nullable String traitOverride, @Nonnull boolean isNeutered, @Nonnull Integer growthStage, @Nullable SupportedMountType mountType) {
        return createHorseItem(health, speed, jump, gender, name, owner, targetInventory, dropIfFull, traitOverride, isNeutered, growthStage, mountType, getConfiguredTextureData());
    }

    @Description("Creates a horseitem with explicit texture/model references and either returns the ItemStack or directly puts it into the targetInventory if provided")
    public static ItemStack createHorseItem(@Nonnull double health, @Nonnull double speed, @Nonnull double jump, @Nonnull String gender, @Nullable String name, @Nullable Player owner, @Nullable Inventory targetInventory, @Nullable boolean dropIfFull, @Nullable String traitOverride, @Nonnull boolean isNeutered, @Nonnull Integer growthStage, @Nullable SupportedMountType mountType, @Nullable HorseItemTextureData textureData) {

        BetterHorses plugin = BetterHorses.getInstance();
        LanguageManager lang = plugin.getLang();
        plugin.debugLog("API_CREATE_ITEM", "START", true, "Creating horse item health=" + health + ", speed=" + speed + ", jump=" + jump + ".");
        SupportedMountType targetMountType = mountType == null ? SupportedMountType.HORSE : mountType;
        isNeutered = isNeutered && NeuteringPolicy.isEnabled(plugin.getConfig());

        String genderSymbol = "male".equalsIgnoreCase(gender) ? lang.getRaw("messages.gender-male") : "female".equalsIgnoreCase(gender) ? lang.getRaw("messages.gender-female") : "?";

        String materialName = plugin.getConfig().getString("settings.horse-item", "SADDLE");
        Material material = Material.getMaterial(materialName.toUpperCase());
        if (material == null || !material.isItem()) material = Material.SADDLE;
        plugin.debugLog("API_CREATE_ITEM", "MATERIAL", true, "Using horse item material " + material + ".");

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        int growth = growthStage == null ? 10 : growthStage;
        if (!HorseDataValidator.isValid(health, health, speed, jump, gender, growth)) {
            throw new IllegalArgumentException("Invalid horse stats, gender, or growth stage");
        }

        PersistentDataContainer data = meta.getPersistentDataContainer();
        data.set(BetterHorseKeys.GENDER, PersistentDataType.STRING, gender);
        data.set(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE, health);
        data.set(BetterHorseKeys.CURRENT_HEALTH, PersistentDataType.DOUBLE, health);
        data.set(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE, speed);
        data.set(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE, jump);
        if(owner != null) {
            data.set(BetterHorseKeys.OWNER, PersistentDataType.STRING, owner.getUniqueId().toString());
        }
        data.set(BetterHorseKeys.NAME, PersistentDataType.STRING, (name == null ? "" : name).replace(ChatColor.GOLD.toString(), ""));
        data.set(BetterHorseKeys.STYLE, PersistentDataType.STRING, Horse.Style.WHITE.name());
        data.set(BetterHorseKeys.COLOR, PersistentDataType.STRING, Horse.Color.CREAMY.name());
        HorseGrowthData.write(data, GrowthState.initial(growth, System.currentTimeMillis()), Availability.DESPAWNED);
        data.set(BetterHorseKeys.MOUNT_TYPE, PersistentDataType.STRING, targetMountType.getEntityType().name());
        HorseSize.ensure(data, plugin.getConfig());
        if (isNeutered) {
            data.set(BetterHorseKeys.NEUTERED, PersistentDataType.BYTE, (byte) 1);
        }
        TrainingManager.ensureTrainingData(data);
        applyResolvedTextureData(meta, textureData);

        FileConfiguration config = plugin.getConfig();
        String traitForLore = null;
        if (config.getBoolean("traits.enabled")) {
            ConfigurationSection traitsSection = config.getConfigurationSection("traits");

            if (traitOverride != null) {
                if (!traitOverride.equalsIgnoreCase("none") && traitsSection != null && traitsSection.isConfigurationSection(traitOverride)) {
                    ConfigurationSection traitConfig = traitsSection.getConfigurationSection(traitOverride);
                    if (traitConfig.getBoolean("enabled", false)) {
                        data.set(BetterHorseKeys.TRAIT, PersistentDataType.STRING, traitOverride.toLowerCase());
                        traitForLore = traitOverride;
                    }
                }
            } else if (traitsSection != null) {
                for (String trait : traitsSection.getKeys(false)) {
                    if (trait.equals("enabled")) continue;
                    ConfigurationSection tSec = traitsSection.getConfigurationSection(trait);
                    if (tSec == null || !tSec.getBoolean("enabled", false)) continue;

                    double chance = tSec.getDouble("chance", 0);
                    if (Math.random() < chance) {
                        data.set(BetterHorseKeys.TRAIT, PersistentDataType.STRING, trait.toLowerCase());
                        traitForLore = trait;
                        break;
                    }
                }
            }
        }

        List<String> lore = buildHorseLore(
                config,
                lang,
                owner,
                data,
                genderSymbol,
                health,
                health,
                speed,
                jump,
                growth,
                traitForLore,
                isNeutered
        );

        meta.setLore(lore);
        meta.setDisplayName(formatHorseItemName(lang, owner, name, genderSymbol));
        item.setItemMeta(meta);

        if(targetInventory != null) {
            plugin.debugLog("API_CREATE_ITEM", "INVENTORY", true, "Adding horse item to target inventory.");
            HashMap<Integer, ItemStack> leftovers = targetInventory.addItem(item);
            if (!leftovers.isEmpty() && dropIfFull) {
                targetInventory.getLocation().getWorld().dropItem(targetInventory.getLocation(), item);
            }
        }

        plugin.debugLog("API_CREATE_ITEM", "COMPLETE", true, "Horse item created with mount type " + targetMountType.getEntityType() + ".");
        return item;
    }

    public static BetterHorse getBetterHorse(AbstractHorse horse) {
        if (!isBetterHorse(horse)) return null;
        return new BetterHorse(horse);
    }

    public static BetterHorseItem getBetterHorse(ItemStack item) {
        if (!isHorseItem(item)) return null;
        return new BetterHorseItem(item);
    }

    public static @Nullable AbstractHorse toHorse(@Nonnull ItemStack item, @Nonnull Player player) {
        if (me.luisgamedev.betterhorses.utils.EmptyHorseItems.hasEmptyMarker(item)) return null;
        normalizeStoredStats(item, player);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;

        PersistentDataContainer data = meta.getPersistentDataContainer();
        HorseSize.ensure(data, BetterHorses.getInstance().getConfig());
        item.setItemMeta(meta);

        Double health = data.get(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE);
        Double currentHealth = data.get(BetterHorseKeys.CURRENT_HEALTH, PersistentDataType.DOUBLE);
        Double speed = data.get(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE);
        Double jump = data.get(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE);
        String gender = data.get(BetterHorseKeys.GENDER, PersistentDataType.STRING);
        String styleStr = data.get(BetterHorseKeys.STYLE, PersistentDataType.STRING);
        String colorStr = data.get(BetterHorseKeys.COLOR, PersistentDataType.STRING);
        String saddleStr = data.get(BetterHorseKeys.SADDLE, PersistentDataType.STRING);
        String saddleData = data.get(BetterHorseKeys.SADDLE_DATA, PersistentDataType.STRING);
        String armorStr = data.get(BetterHorseKeys.ARMOR, PersistentDataType.STRING);
        String armorData = data.get(BetterHorseKeys.ARMOR_DATA, PersistentDataType.STRING);
        Byte chested = data.get(BetterHorseKeys.CHESTED, PersistentDataType.BYTE);
        String chestContents = data.get(BetterHorseKeys.CHEST_CONTENTS, PersistentDataType.STRING);
        String customName = data.get(BetterHorseKeys.NAME, PersistentDataType.STRING);
        String trait = data.get(BetterHorseKeys.TRAIT, PersistentDataType.STRING);
        Byte neutered = data.get(BetterHorseKeys.NEUTERED, PersistentDataType.BYTE);
        Integer storedStage = data.get(BetterHorseKeys.GROWTH_STAGE, PersistentDataType.INTEGER);
        Integer vanillaAge = data.get(BetterHorseKeys.VANILLA_AGE, PersistentDataType.INTEGER);
        String mountTypeName = data.get(BetterHorseKeys.MOUNT_TYPE, PersistentDataType.STRING);
        boolean camelHusk = data.has(BetterHorseKeys.CAMEL_HUSK, PersistentDataType.BYTE)
                && data.getOrDefault(BetterHorseKeys.CAMEL_HUSK, PersistentDataType.BYTE, (byte) 0) == (byte) 1;
        long brushTrainingCooldown = data.getOrDefault(BetterHorseKeys.TRAINING_BRUSH_COOLDOWN, PersistentDataType.LONG, 0L);
        long feedTrainingCooldown = data.getOrDefault(BetterHorseKeys.TRAINING_FEED_COOLDOWN, PersistentDataType.LONG, 0L);
        Long cooldown = data.has(BetterHorseKeys.COOLDOWN, PersistentDataType.LONG)
                ? data.get(BetterHorseKeys.COOLDOWN, PersistentDataType.LONG)
                : null;

        int growthStage = storedStage != null ? storedStage : 10;
        // Vanilla babies saved while custom growth was disabled have no custom progress.
        if (vanillaAge != null && vanillaAge < 0 && growthStage == GrowthScale.MAX_STAGE) {
            growthStage = 1;
        }
        boolean undeadSkeleton = data.has(BetterHorseKeys.UNDEAD_SKELETON, PersistentDataType.BYTE);
        SupportedMountType mountType = undeadSkeleton ? SupportedMountType.SKELETON_HORSE : SupportedMountType.fromNameOrDefault(mountTypeName);

        double restoredHealth = currentHealth == null ? (health == null ? Double.NaN : health) : currentHealth;
        if (health != null) {
            restoredHealth = HorseDataValidator.normalizeCurrentHealth(health, restoredHealth);
        }
        if (health == null || speed == null || jump == null || gender == null
                || !HorseDataValidator.isValid(health, restoredHealth, speed, jump, gender, growthStage)) {
            return null;
        }

        if (!undeadSkeleton && !mountType.isEnabled(BetterHorses.getInstance().getConfig())) {
            return null;
        }

        // Calculate on the detached item data. A failed or cancelled spawn must not
        // consume elapsed time or reset the source item's growth clock.
        FileConfiguration growthConfig = BetterHorses.getInstance().getConfig();
        long growthNow = System.currentTimeMillis();
        long growthInterval = GrowthProgress.intervalMillis(growthConfig.getInt("horse-growth-settings.time-until-adult", 60));
        GrowthState restoredGrowth = growthStage != (storedStage == null ? 10 : storedStage)
                ? GrowthState.initial(growthStage, growthNow)
                : HorseGrowthData.read(data, growthStage, growthNow, growthInterval);
        restoredGrowth = restoredGrowth.advance(growthNow, growthInterval,
                MountConfig.isGrowthEnabled(growthConfig, mountType) && Availability.DESPAWNED.accrues(growthConfig));
        growthStage = restoredGrowth.stage();

        // Reject unreadable inventory data before inserting an incomplete replacement into the world.
        try {
            validateStoredInventory(data);
        } catch (RuntimeException exception) {
            BetterHorses.getInstance().getLogger().warning("Could not read stored mount inventory: " + exception.getMessage());
            return null;
        }

        AbstractHorse horse;
        try {
            if (camelHusk && mountType == SupportedMountType.CAMEL) {
                Entity spawnedEntity = player.getWorld().spawnEntity(
                        player.getLocation(),
                        org.bukkit.entity.EntityType.valueOf("CAMEL_HUSK")
                );
                horse = spawnedEntity instanceof AbstractHorse spawnedHorse ? spawnedHorse : null;
                if (horse == null) spawnedEntity.remove();
            } else {
                horse = mountType.spawn(player.getLocation());
            }
        } catch (Exception e) {
            return null;
        }

        if (horse == null || !horse.isValid()) {
            return null;
        }

        try {

        double maxScale = BetterHorses.getInstance().getConfig().getDouble("horse-growth-settings.max-size", 1.3);
        int threshold = GrowthScale.normalize(BetterHorses.getInstance().getConfig().getInt("horse-growth-settings.ride-and-breed-threshhold", 7));

        if (MountConfig.isGrowthEnabled(BetterHorses.getInstance().getConfig(), mountType)) {
            if (growthStage >= threshold) {
                horse.setAdult();
                horse.setAgeLock(false);
            } else {
                horse.setBaby();
                horse.setAgeLock(true);
            }
            HorseGrowthData.write(horse.getPersistentDataContainer(), restoredGrowth, Availability.LOADED);
        } else if (vanillaAge != null) {
            horse.setAge(vanillaAge);
            horse.setAgeLock(false);
        }

        setAttribute(horse, AttributeResolver.generic("MAX_HEALTH"), health);
        setAttribute(horse, AttributeResolver.generic("MOVEMENT_SPEED"), speed);
        setAttribute(horse, AttributeResolver.horseJumpStrength(), jump);
        horse.setHealth(restoredHealth);
        horse.setTamed(true);
        // Horse items are transferable: the player spawning this item becomes its owner.
        horse.setOwner(player);

        PersistentDataContainer horseData = horse.getPersistentDataContainer();
        HorseSize.copy(data, horseData, BetterHorses.getInstance().getConfig());
        double growthScale = MountConfig.isGrowthEnabled(BetterHorses.getInstance().getConfig(), mountType)
                ? GrowthScale.forStageUnclamped(growthStage, maxScale, horse.isAdult(),
                        GrowthScale.babyScale(mountType.name(), Bukkit.getBukkitVersion())) : 1.0D;
        if (MountConfig.isGrowthEnabled(BetterHorses.getInstance().getConfig(), mountType)) {
            HorseSize.apply(horse, growthScale, BetterHorses.getInstance().getConfig());
        } else {
            HorseSize.applyWithoutGrowth(horse, BetterHorses.getInstance().getConfig());
        }
        horseData.set(BetterHorseKeys.BASE_HEALTH, PersistentDataType.DOUBLE,
                data.getOrDefault(BetterHorseKeys.BASE_HEALTH, PersistentDataType.DOUBLE, health));
        horseData.set(BetterHorseKeys.BASE_SPEED, PersistentDataType.DOUBLE,
                data.getOrDefault(BetterHorseKeys.BASE_SPEED, PersistentDataType.DOUBLE, speed));
        horseData.set(BetterHorseKeys.BASE_JUMP, PersistentDataType.DOUBLE,
                data.getOrDefault(BetterHorseKeys.BASE_JUMP, PersistentDataType.DOUBLE, jump));
        horseData.set(BetterHorseKeys.TRAINING_RIDING_UNITS, PersistentDataType.DOUBLE,
                data.getOrDefault(BetterHorseKeys.TRAINING_RIDING_UNITS, PersistentDataType.DOUBLE, 0.0));
        horseData.set(BetterHorseKeys.TRAINING_BRUSHING_UNITS, PersistentDataType.DOUBLE,
                data.getOrDefault(BetterHorseKeys.TRAINING_BRUSHING_UNITS, PersistentDataType.DOUBLE, 0.0));
        horseData.set(BetterHorseKeys.TRAINING_FEEDING_UNITS, PersistentDataType.DOUBLE,
                data.getOrDefault(BetterHorseKeys.TRAINING_FEEDING_UNITS, PersistentDataType.DOUBLE, 0.0));
        horseData.set(BetterHorseKeys.TRAINING_BRUSH_COOLDOWN, PersistentDataType.LONG, brushTrainingCooldown);
        horseData.set(BetterHorseKeys.TRAINING_FEED_COOLDOWN, PersistentDataType.LONG, feedTrainingCooldown);

        horseData.set(BetterHorseKeys.OWNER, PersistentDataType.STRING, player.getUniqueId().toString());
        horseData.set(BetterHorseKeys.GENDER, PersistentDataType.STRING, gender);
        horseData.set(BetterHorseKeys.MOUNT_TYPE, PersistentDataType.STRING, mountType.getEntityType().name());
        if (camelHusk) {
            horseData.set(BetterHorseKeys.CAMEL_HUSK, PersistentDataType.BYTE, (byte) 1);
        }
        copyTextureData(data, horseData);
        copyUndeadData(data, horseData);
        TraitRegistry.copyCooldowns(data, horseData);

        if (trait != null && !trait.isBlank()) {
            horseData.set(BetterHorseKeys.TRAIT, PersistentDataType.STRING, trait);
        }
        if (neutered != null && neutered == (byte) 1) {
            horseData.set(BetterHorseKeys.NEUTERED, PersistentDataType.BYTE, (byte) 1);
        }
        if (cooldown != null) {
            horseData.set(BetterHorseKeys.COOLDOWN, PersistentDataType.LONG, cooldown);
        }

        if (customName != null && !customName.isBlank()) {
            horse.setCustomName(BetterHorses.getInstance().getLang().parseToString(player, customName));
            horse.setCustomNameVisible(true);
        }

        if (!undeadSkeleton && horse instanceof Horse h) {
            try {
                h.setStyle(Horse.Style.valueOf(styleStr));
                h.setColor(Horse.Color.valueOf(colorStr));
            } catch (Exception ignored) {}
        }

        if (saddleStr != null || saddleData != null) {
            ItemStack restoredSaddle = restoreEquipment(saddleData, saddleStr);
            if (restoredSaddle == null) throw new IllegalArgumentException("Invalid saddle data");
            horse.getInventory().setSaddle(restoredSaddle);
        }
        if (horse instanceof Llama llama) restoreLlama(llama, data);
        restoreChestContents(horse, chested != null && chested == (byte) 1, chestContents);
        if (!undeadSkeleton && (armorStr != null || armorData != null)) {
            ItemStack armorItem = restoreArmorItem(armorStr, armorData);
            if (armorItem == null) throw new IllegalArgumentException("Invalid armor data");
            HorseArmorUtils.setArmor(horse.getInventory(), armorItem);
        }

        // Restore gameplay bonuses only after genetic stats, training, and current HP are loaded.
        // Recalculation preserves the stored health fraction and replaces its own modifiers.
        TrainingManager.recalculateAndApplyBonuses(horse);
        if (BetterHorses.getInstance().getHorseGrowthManager() != null) {
            BetterHorses.getInstance().getHorseGrowthManager().reconcile(horse);
        }
        if (BetterHorses.getInstance().getTraitParticleTask() != null) {
            BetterHorses.getInstance().getTraitParticleTask().reconcile(horse);
        }
        return horse;
        } catch (RuntimeException exception) {
            BetterHorses.getInstance().getLogger().warning("Could not restore mount: " + exception.getMessage());
            horse.remove();
            return null;
        }
    }

    public static @Nullable ItemStack toItem(@Nonnull AbstractHorse horse, @Nullable Player ownerOverride) {
        BetterHorses plugin = BetterHorses.getInstance();
        LanguageManager lang = plugin.getLang();
        PersistentDataContainer data = horse.getPersistentDataContainer();
        HorseSize.ensure(data, plugin.getConfig());

        boolean undeadSkeleton = horse instanceof SkeletonHorse && data.has(BetterHorseKeys.UNDEAD_SKELETON, PersistentDataType.BYTE);
        SupportedMountType mountType = undeadSkeleton
                ? SupportedMountType.SKELETON_HORSE
                : SupportedMountType.fromEntity(horse)
                .filter(type -> type.isEnabled(plugin.getConfig()))
                .orElse(null);
        if (mountType == null) return null;

        NamespacedKey genderKey = BetterHorseKeys.GENDER;
        NamespacedKey traitKey = BetterHorseKeys.TRAIT;
        NamespacedKey neuterKey = BetterHorseKeys.NEUTERED;
        NamespacedKey cooldownKey = BetterHorseKeys.COOLDOWN;

        String gender;
        if (!data.has(genderKey, PersistentDataType.STRING)) {
            gender = Math.random() < 0.5 ? "male" : "female";
            data.set(genderKey, PersistentDataType.STRING, gender);
            plugin.refreshMountShaders(horse);
        } else {
            gender = data.getOrDefault(genderKey, PersistentDataType.STRING, "unknown");
        }

        String trait = data.has(traitKey, PersistentDataType.STRING) ? data.get(traitKey, PersistentDataType.STRING) : null;
        boolean isNeutered = data.has(neuterKey, PersistentDataType.BYTE) && data.get(neuterKey, PersistentDataType.BYTE) == (byte) 1;
        Long cooldown = data.has(cooldownKey, PersistentDataType.LONG) ? data.get(cooldownKey, PersistentDataType.LONG) : null;

        int growthStage;
        GrowthState growthState = null;
        if (MountConfig.isGrowthEnabled(plugin.getConfig(), mountType)) {
            if (plugin.getHorseGrowthManager() != null) {
                growthState = plugin.getHorseGrowthManager().snapshot(horse);
            }
            if (growthState == null) {
                long now = System.currentTimeMillis();
                long interval = GrowthProgress.intervalMillis(plugin.getConfig().getInt("horse-growth-settings.time-until-adult", 60));
                boolean occupied = horse.getPassengers().stream().anyMatch(passenger -> !HorseInspectionManager.isInspectionDisplay(passenger));
                int initialStage = horse.isAdult() ? GrowthScale.MAX_STAGE : 1;
                growthState = occupied && !data.has(BetterHorseKeys.GROWTH_PROGRESS_MILLIS, PersistentDataType.LONG)
                        ? GrowthState.initial(data.getOrDefault(BetterHorseKeys.GROWTH_STAGE, PersistentDataType.INTEGER, initialStage), now)
                        : HorseGrowthData.read(data, initialStage, now, interval).advance(now, interval, !occupied);
                HorseGrowthData.write(data, growthState, occupied ? Availability.MOUNTED : Availability.LOADED);
            }
            growthStage = growthState.stage();
        } else {
            growthStage = 10;
        }

        String genderSymbol = gender.equalsIgnoreCase("male") ? lang.getRaw("messages.gender-male") : gender.equalsIgnoreCase("female") ? lang.getRaw("messages.gender-female") : "?";

        TraitRegistry.revertDashBoostIfActive(horse);
        TrainingManager.ensureBaseStats(horse);

        double maxHealth = HorseStats.maxHealth(horse);
        double currentHealth = HorseDataValidator.normalizeCurrentHealth(maxHealth, HorseStats.currentHealth(horse));
        double speed = HorseStats.speed(horse);
        double jump = HorseStats.jump(horse);

        Horse.Style style = horse instanceof Horse ? ((Horse) horse).getStyle() : Horse.Style.WHITE;
        Horse.Color color = horse instanceof Horse ? ((Horse) horse).getColor() : Horse.Color.WHITE;
        AbstractHorseInventory inv = horse.getInventory();
        ItemStack saddle = inv.getSaddle();
        ItemStack armor = HorseArmorUtils.getArmor(inv);
        boolean carryingChest = isCarryingChest(horse);
        if (carryingChest && !plugin.getConfig().getBoolean("settings.allow-chested-mount-despawn", false)) {
            return null;
        }
        // Finish every inventory serialization before returning a consumable horse item.
        // A failed snapshot must leave the live mount available to the caller.
        String serializedChestContents;
        String serializedSaddle;
        String serializedArmor;
        String serializedDecor;
        try {
            serializedChestContents = carryingChest ? serializeStorageContents(inv.getStorageContents()) : null;
            serializedSaddle = saddle == null ? null : Base64.getEncoder().encodeToString(ItemStackSerialization.serialize(saddle));
            serializedArmor = armor == null ? null : Base64.getEncoder().encodeToString(ItemStackSerialization.serialize(armor));
            ItemStack decor = horse instanceof Llama llama ? llama.getInventory().getDecor() : null;
            serializedDecor = decor == null ? null : Base64.getEncoder().encodeToString(ItemStackSerialization.serialize(decor));
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Could not capture mount inventory: " + exception.getMessage());
            return null;
        }

        ItemStack item = new ItemStack(getHorseItemMaterial());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        PersistentDataContainer itemData = meta.getPersistentDataContainer();

        itemData.set(genderKey, PersistentDataType.STRING, gender);
        String name = horse.getCustomName() != null ? horse.getCustomName() : mountType.getDisplayNameTemplate(lang);
        meta.setDisplayName(formatHorseItemName(lang, ownerOverride, name, genderSymbol));

        List<String> lore = buildHorseLore(
                plugin.getConfig(),
                lang,
                ownerOverride,
                data,
                genderSymbol,
                currentHealth,
                maxHealth,
                speed,
                jump,
                growthStage,
                trait,
                isNeutered
        );
        meta.setLore(lore);

        if (horse.getCustomName() != null) {
            itemData.set(BetterHorseKeys.NAME, PersistentDataType.STRING, horse.getCustomName());
        }
        itemData.set(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE, maxHealth);
        itemData.set(BetterHorseKeys.CURRENT_HEALTH, PersistentDataType.DOUBLE, currentHealth);
        itemData.set(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE, speed);
        itemData.set(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE, jump);
        itemData.set(BetterHorseKeys.BASE_HEALTH, PersistentDataType.DOUBLE, data.getOrDefault(BetterHorseKeys.BASE_HEALTH, PersistentDataType.DOUBLE, maxHealth));
        itemData.set(BetterHorseKeys.BASE_SPEED, PersistentDataType.DOUBLE, data.getOrDefault(BetterHorseKeys.BASE_SPEED, PersistentDataType.DOUBLE, speed));
        itemData.set(BetterHorseKeys.BASE_JUMP, PersistentDataType.DOUBLE, data.getOrDefault(BetterHorseKeys.BASE_JUMP, PersistentDataType.DOUBLE, jump));
        itemData.set(BetterHorseKeys.TRAINING_RIDING_UNITS, PersistentDataType.DOUBLE, data.getOrDefault(BetterHorseKeys.TRAINING_RIDING_UNITS, PersistentDataType.DOUBLE, 0.0));
        itemData.set(BetterHorseKeys.TRAINING_BRUSHING_UNITS, PersistentDataType.DOUBLE, data.getOrDefault(BetterHorseKeys.TRAINING_BRUSHING_UNITS, PersistentDataType.DOUBLE, 0.0));
        itemData.set(BetterHorseKeys.TRAINING_FEEDING_UNITS, PersistentDataType.DOUBLE, data.getOrDefault(BetterHorseKeys.TRAINING_FEEDING_UNITS, PersistentDataType.DOUBLE, 0.0));
        itemData.set(BetterHorseKeys.TRAINING_BRUSH_COOLDOWN, PersistentDataType.LONG, data.getOrDefault(BetterHorseKeys.TRAINING_BRUSH_COOLDOWN, PersistentDataType.LONG, 0L));
        itemData.set(BetterHorseKeys.TRAINING_FEED_COOLDOWN, PersistentDataType.LONG, data.getOrDefault(BetterHorseKeys.TRAINING_FEED_COOLDOWN, PersistentDataType.LONG, 0L));

        String ownerUUID = Optional.ofNullable(horse.getOwner()).map(AnimalTamer::getUniqueId).map(Object::toString)
                .orElse(ownerOverride == null ? null : ownerOverride.getUniqueId().toString());
        if (ownerUUID != null) {
            itemData.set(BetterHorseKeys.OWNER, PersistentDataType.STRING, ownerUUID);
        }

        itemData.set(BetterHorseKeys.STYLE, PersistentDataType.STRING, style.name());
        itemData.set(BetterHorseKeys.COLOR, PersistentDataType.STRING, color.name());
        HorseGrowthData.write(itemData, growthState == null ? GrowthState.initial(growthStage, System.currentTimeMillis()) : growthState,
                Availability.DESPAWNED);
        HorseSize.copy(data, itemData, plugin.getConfig());
        itemData.set(BetterHorseKeys.VANILLA_AGE, PersistentDataType.INTEGER, horse.getAge());
        itemData.set(BetterHorseKeys.MOUNT_TYPE, PersistentDataType.STRING, mountType.getEntityType().name());
        if (horse.getType().name().equals("CAMEL_HUSK")
                || data.getOrDefault(BetterHorseKeys.CAMEL_HUSK, PersistentDataType.BYTE, (byte) 0) == (byte) 1) {
            itemData.set(BetterHorseKeys.CAMEL_HUSK, PersistentDataType.BYTE, (byte) 1);
        }
        copyUndeadData(data, itemData);
        TraitRegistry.copyCooldowns(data, itemData);
        if (trait != null) itemData.set(traitKey, PersistentDataType.STRING, trait.toLowerCase());
        if (isNeutered) itemData.set(neuterKey, PersistentDataType.BYTE, (byte) 1);
        if (cooldown != null) itemData.set(BetterHorseKeys.COOLDOWN, PersistentDataType.LONG, cooldown);
        if (saddle != null) {
            itemData.set(BetterHorseKeys.SADDLE, PersistentDataType.STRING, saddle.getType().name());
            itemData.set(BetterHorseKeys.SADDLE_DATA, PersistentDataType.STRING, serializedSaddle);
        }
        if (armor != null) {
            itemData.set(BetterHorseKeys.ARMOR, PersistentDataType.STRING, armor.getType().name());
            itemData.set(BetterHorseKeys.ARMOR_DATA, PersistentDataType.STRING, serializedArmor);
        }
        if (carryingChest) {
            itemData.set(BetterHorseKeys.CHESTED, PersistentDataType.BYTE, (byte) 1);
            if (serializedChestContents != null) {
                itemData.set(BetterHorseKeys.CHEST_CONTENTS, PersistentDataType.STRING, serializedChestContents);
            }
        }
        if (horse instanceof Llama llama) {
            itemData.set(BetterHorseKeys.LLAMA_STRENGTH, PersistentDataType.INTEGER, llama.getStrength());
            itemData.set(BetterHorseKeys.LLAMA_COLOR, PersistentDataType.STRING, llama.getColor().name());
            if (serializedDecor != null) itemData.set(BetterHorseKeys.LLAMA_DECOR, PersistentDataType.STRING, serializedDecor);
        }
        applyResolvedTextureData(meta, readTextureData(data));

        item.setItemMeta(meta);
        return item;
    }


    private static boolean isCarryingChest(AbstractHorse horse) {
        return horse instanceof ChestedHorse chestedHorse && chestedHorse.isCarryingChest();
    }

    private static void restoreChestContents(AbstractHorse horse, boolean carryingChest, @Nullable String serializedContents) {
        if (!carryingChest) return;
        if (!(horse instanceof ChestedHorse chestedHorse)) {
            throw new IllegalArgumentException("Stored chest does not match mount type");
        }
        chestedHorse.setCarryingChest(true);
        // Older item formats could store only the empty-chest flag.
        if (serializedContents == null) return;
        ItemStack[] contents = deserializeStorageContents(serializedContents);
        if (contents.length > horse.getInventory().getStorageContents().length) {
            throw new IllegalArgumentException("Stored chest exceeds mount capacity");
        }
        horse.getInventory().setStorageContents(contents);
    }

    private static @Nullable ItemStack restoreEquipment(@Nullable String encoded, @Nullable String legacyMaterial) {
        if (encoded != null) {
            if (encoded.isBlank()) throw new IllegalArgumentException("Empty equipment payload");
            return ItemStackSerialization.deserialize(Base64.getDecoder().decode(encoded));
        }
        Material material = legacyMaterial == null ? null : Material.matchMaterial(legacyMaterial);
        return material == null || !material.isItem() ? null : new ItemStack(material);
    }

    private static void validateStoredInventory(PersistentDataContainer data) {
        String saddle = data.get(BetterHorseKeys.SADDLE, PersistentDataType.STRING);
        String saddleData = data.get(BetterHorseKeys.SADDLE_DATA, PersistentDataType.STRING);
        if ((saddle != null || saddleData != null) && restoreEquipment(saddleData, saddle) == null) {
            throw new IllegalArgumentException("Invalid stored saddle");
        }
        String armor = data.get(BetterHorseKeys.ARMOR, PersistentDataType.STRING);
        String armorData = data.get(BetterHorseKeys.ARMOR_DATA, PersistentDataType.STRING);
        if ((armor != null || armorData != null) && restoreEquipment(armorData, armor) == null) {
            throw new IllegalArgumentException("Invalid stored armor");
        }
        String decor = data.get(BetterHorseKeys.LLAMA_DECOR, PersistentDataType.STRING);
        if (decor != null) restoreEquipment(decor, Material.WHITE_CARPET.name());
        String chest = data.get(BetterHorseKeys.CHEST_CONTENTS, PersistentDataType.STRING);
        if (chest != null) deserializeStorageContents(chest);
    }

    private static void restoreLlama(Llama llama, PersistentDataContainer data) {
        Integer strength = data.get(BetterHorseKeys.LLAMA_STRENGTH, PersistentDataType.INTEGER);
        if (strength != null) {
            if (strength < 1 || strength > 5) throw new IllegalArgumentException("Invalid llama strength");
            llama.setStrength(strength);
        }
        String color = data.get(BetterHorseKeys.LLAMA_COLOR, PersistentDataType.STRING);
        if (color != null) llama.setColor(Llama.Color.valueOf(color));
        String decor = data.get(BetterHorseKeys.LLAMA_DECOR, PersistentDataType.STRING);
        if (decor != null) {
            ItemStack item = restoreEquipment(decor, Material.WHITE_CARPET.name());
            if (item == null) throw new IllegalArgumentException("Invalid llama decor");
            llama.getInventory().setDecor(item);
        }
    }

    private static String serializeStorageContents(ItemStack[] contents) {
        if (contents == null || contents.length > 256) throw new IllegalArgumentException("Invalid chest inventory size");
        try (ByteArrayOutputStream byteOutput = new ByteArrayOutputStream();
             BukkitObjectOutputStream output = new BukkitObjectOutputStream(byteOutput)) {
            output.writeInt(contents.length);
            for (ItemStack content : contents) output.writeObject(content);
            return Base64.getEncoder().encodeToString(byteOutput.toByteArray());
        } catch (IOException exception) {
            throw new IllegalArgumentException("Could not serialize chest inventory", exception);
        }
    }

    private static ItemStack[] deserializeStorageContents(String serializedContents) {
        if (serializedContents == null || serializedContents.isBlank()) {
            throw new IllegalArgumentException("Empty chest inventory payload");
        }
        if (serializedContents.length() > 12 * 1024 * 1024) throw new IllegalArgumentException("Stored chest is too large");
        byte[] bytes = Base64.getDecoder().decode(serializedContents);
        if (bytes.length > 8 * 1024 * 1024) throw new IllegalArgumentException("Stored chest is too large");
        try (ByteArrayInputStream byteInput = new ByteArrayInputStream(bytes);
             BukkitObjectInputStream input = new BukkitObjectInputStream(byteInput)) {
            input.setObjectInputFilter(info -> info.depth() > 64 || info.references() > 100_000
                    || info.arrayLength() > 1_000_000 || info.streamBytes() > 8 * 1024 * 1024
                    ? java.io.ObjectInputFilter.Status.REJECTED : java.io.ObjectInputFilter.Status.UNDECIDED);
            int length = input.readInt();
            if (length < 0 || length > 256) throw new IOException("Invalid chest inventory size");
            ItemStack[] contents = new ItemStack[length];
            for (int i = 0; i < length; i++) {
                Object object = input.readObject();
                if (object != null && !(object instanceof ItemStack)) throw new IOException("Invalid chest inventory entry");
                contents[i] = (ItemStack) object;
            }
            return contents;
        } catch (IOException | ClassNotFoundException | IllegalArgumentException exception) {
            throw new IllegalArgumentException("Could not decode chest inventory", exception);
        }
    }

    public static HorseItemTextureData getConfiguredTextureData() {
        FileConfiguration config = BetterHorses.getInstance().getConfig();
        return new HorseItemTextureData(
                config.getInt("settings.texture.custom-model-data", 0),
                config.getString("settings.texture.item-model", ""),
                config.getString("settings.texture.cit-string", ""),
                config.getString("settings.texture.model-string", "")
        );
    }

    private static boolean shouldOverrideTextureData() {
        return BetterHorses.getInstance().getConfig().getBoolean("settings.texture.override-texture-data", false);
    }

    private static HorseItemTextureData resolveTextureData(@Nullable HorseItemTextureData textureData) {
        HorseItemTextureData configured = getConfiguredTextureData();
        HorseItemTextureData stored = textureData == null ? HorseItemTextureData.empty() : textureData;
        if (shouldOverrideTextureData()) {
            return configured;
        }
        return new HorseItemTextureData(
                stored.getCustomModelData() != null ? stored.getCustomModelData() : configured.getCustomModelData(),
                stored.getItemModel() != null ? stored.getItemModel() : configured.getItemModel(),
                stored.getCitString() != null ? stored.getCitString() : configured.getCitString(),
                stored.getModelString() != null ? stored.getModelString() : configured.getModelString()
        );
    }

    private static void applyResolvedTextureData(ItemMeta meta, @Nullable HorseItemTextureData textureData) {
        applyTextureData(meta, resolveTextureData(textureData));
    }

    public static HorseItemTextureData getTextureData(@Nonnull ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return HorseItemTextureData.empty();
        HorseItemTextureData pdcData = readTextureData(meta.getPersistentDataContainer());
        Integer cmd = meta.hasCustomModelData() ? Integer.valueOf(meta.getCustomModelData()) : pdcData.getCustomModelData();
        return new HorseItemTextureData(cmd, pdcData.getItemModel(), pdcData.getCitString(), pdcData.getModelString());
    }

    public static void applyTextureData(@Nonnull ItemStack item, @Nullable HorseItemTextureData textureData) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        applyTextureData(meta, textureData);
        item.setItemMeta(meta);
    }

    private static HorseItemTextureData readTextureData(PersistentDataContainer data) {
        return new HorseItemTextureData(
                data.get(BetterHorseKeys.TEXTURE_CUSTOM_MODEL_DATA, PersistentDataType.INTEGER),
                data.get(BetterHorseKeys.TEXTURE_ITEM_MODEL, PersistentDataType.STRING),
                data.get(BetterHorseKeys.TEXTURE_CIT_STRING, PersistentDataType.STRING),
                data.get(BetterHorseKeys.TEXTURE_MODEL_STRING, PersistentDataType.STRING)
        );
    }

    private static void copyUndeadData(PersistentDataContainer source, PersistentDataContainer target) {
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_SKELETON, PersistentDataType.BYTE);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_TYPE, PersistentDataType.STRING);
        copyGeneticStat(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_HEALTH);
        copyGeneticStat(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_SPEED);
        copyGeneticStat(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_JUMP);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_COLOR, PersistentDataType.STRING);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_STYLE, PersistentDataType.STRING);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_AGE, PersistentDataType.INTEGER);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_AGE_LOCK, PersistentDataType.BYTE);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_LLAMA_STRENGTH, PersistentDataType.INTEGER);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ORIGINAL_LLAMA_COLOR, PersistentDataType.STRING);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_ARMOR_DATA, PersistentDataType.BYTE_ARRAY);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_CHESTED, PersistentDataType.BYTE);
        copyPdcKey(source, target, BetterHorseKeys.UNDEAD_CHEST_CONTENTS, PersistentDataType.STRING);
    }

    private static void copyGeneticStat(PersistentDataContainer source, PersistentDataContainer target, NamespacedKey key) {
        if (!source.has(key, PersistentDataType.DOUBLE)) return;
        Double value = HorseStats.stored(source, key);
        if (value != null) target.set(key, PersistentDataType.DOUBLE, value);
    }

    private static <T, Z> void copyPdcKey(PersistentDataContainer source, PersistentDataContainer target, NamespacedKey key, PersistentDataType<T, Z> type) {
        if (source.has(key, type)) {
            target.set(key, type, source.get(key, type));
        }
    }

    private static void copyTextureData(PersistentDataContainer source, PersistentDataContainer target) {
        applyTextureData(target, readTextureData(source));
    }

    private static void applyTextureData(ItemMeta meta, @Nullable HorseItemTextureData textureData) {
        PersistentDataContainer data = meta.getPersistentDataContainer();
        applyTextureData(data, textureData);
        HorseItemTextureData normalized = textureData == null ? HorseItemTextureData.empty() : textureData;
        meta.setCustomModelData(normalized.getCustomModelData());
        applyItemModel(meta, normalized.getItemModel());
    }

    private static void applyTextureData(PersistentDataContainer data, @Nullable HorseItemTextureData textureData) {
        HorseItemTextureData normalized = textureData == null ? HorseItemTextureData.empty() : textureData;
        setOrRemove(data, BetterHorseKeys.TEXTURE_CUSTOM_MODEL_DATA, PersistentDataType.INTEGER, normalized.getCustomModelData());
        setOrRemove(data, BetterHorseKeys.TEXTURE_ITEM_MODEL, PersistentDataType.STRING, normalized.getItemModel());
        setOrRemove(data, BetterHorseKeys.TEXTURE_CIT_STRING, PersistentDataType.STRING, normalized.getCitString());
        setOrRemove(data, BetterHorseKeys.TEXTURE_MODEL_STRING, PersistentDataType.STRING, normalized.getModelString());
    }

    private static <T> void setOrRemove(PersistentDataContainer data, NamespacedKey key, PersistentDataType<?, T> type, @Nullable T value) {
        if (value == null) {
            data.remove(key);
        } else {
            data.set(key, type, value);
        }
    }

    private static void applyItemModel(ItemMeta meta, @Nullable String itemModel) {
        try {
            Method method = meta.getClass().getMethod("setItemModel", NamespacedKey.class);
            NamespacedKey key = itemModel == null ? null : NamespacedKey.fromString(itemModel);
            if (itemModel == null || key != null) {
                method.invoke(meta, key);
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
    }

    private static String formatHorseItemName(LanguageManager lang, @Nullable Player player, @Nullable String name, String genderSymbol) {
        String displayName = name == null || name.isBlank() ? lang.getRaw("messages.horse") : name;
        return lang.getFormattedRaw(player, "messages.horse-item-name", "%name%", displayName, "%gender%", genderSymbol);
    }

    private static @Nullable ItemStack restoreArmorItem(@Nullable String armorMaterial, @Nullable String serializedArmor) {
        return restoreEquipment(serializedArmor, armorMaterial);
    }

    private static List<String> buildHorseLore(
            FileConfiguration config,
            LanguageManager lang,
            @Nullable Player player,
            PersistentDataContainer data,
            String genderSymbol,
            double currentHealth,
            double maxHealth,
            double speed,
            double jump,
            int growth,
            @Nullable String trait,
            boolean isNeutered
    ) {
        List<String> lore = new ArrayList<>();
        Object layout = config.get("settings.horse-item-lore-layout");
        if (!(layout instanceof List<?>)) {
            layout = getDefaultHorseLoreLayout();
        }

        appendLoreLayoutNodes(
                layout,
                lore,
                config,
                lang,
                player,
                data,
                genderSymbol,
                currentHealth,
                maxHealth,
                speed,
                jump,
                growth,
                trait,
                isNeutered
        );

        return lore;
    }

    private static List<Object> getDefaultHorseLoreLayout() {
        List<Object> layout = new ArrayList<>();

        List<Object> statsChildren = new ArrayList<>();
        statsChildren.add("gender");
        statsChildren.add("health");
        statsChildren.add("speed");
        statsChildren.add("jump");
        statsChildren.add("growth");
        statsChildren.add("blank");
        layout.add(Map.of("stats", statsChildren));

        List<Object> trainingChildren = new ArrayList<>();
        trainingChildren.add("riding");
        trainingChildren.add("brushing");
        trainingChildren.add("feeding");
        trainingChildren.add("blank");
        layout.add(Map.of("training", trainingChildren));

        layout.add(Map.of("trait", List.of("blank")));
        layout.add("neutered");
        return layout;
    }

    private static void appendLoreLayoutNodes(
            Object node,
            List<String> lore,
            FileConfiguration config,
            LanguageManager lang,
            @Nullable Player player,
            PersistentDataContainer data,
            String genderSymbol,
            double currentHealth,
            double maxHealth,
            double speed,
            double jump,
            int growth,
            @Nullable String trait,
            boolean isNeutered
    ) {
        if (node instanceof List<?> list) {
            for (Object child : list) {
                appendLoreLayoutNodes(child, lore, config, lang, player, data, genderSymbol, currentHealth, maxHealth, speed, jump, growth, trait, isNeutered);
            }
            return;
        }

        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String rawPart = String.valueOf(entry.getKey());
                List<String> sectionLines = resolveHorseLoreLines(rawPart, config, lang, player, data, genderSymbol, currentHealth, maxHealth, speed, jump, growth, trait, isNeutered);
                boolean parentIsGroup = sectionLines.isEmpty() && !isDirectLoreLineToken(rawPart);
                if (!sectionLines.isEmpty()) {
                    lore.addAll(sectionLines);
                }

                if (!sectionLines.isEmpty() || parentIsGroup) {
                    appendLoreLayoutNodes(entry.getValue(), lore, config, lang, player, data, genderSymbol, currentHealth, maxHealth, speed, jump, growth, trait, isNeutered);
                }
            }
            return;
        }

        if (node instanceof String rawPart) {
            lore.addAll(resolveHorseLoreLines(rawPart, config, lang, player, data, genderSymbol, currentHealth, maxHealth, speed, jump, growth, trait, isNeutered));
        }
    }

    private static boolean isDirectLoreLineToken(String rawPart) {
        String part = rawPart == null ? "" : rawPart.trim().toLowerCase();
        return switch (part) {
            case "gender", "health", "speed", "jump", "growth", "trait", "neutered", "training", "blank", "riding", "brushing", "feeding" -> true;
            default -> part.startsWith("literal:");
        };
    }

    private static List<String> resolveHorseLoreLines(
            String rawPart,
            FileConfiguration config,
            LanguageManager lang,
            @Nullable Player player,
            PersistentDataContainer data,
            String genderSymbol,
            double currentHealth,
            double maxHealth,
            double speed,
            double jump,
            int growth,
            @Nullable String trait,
            boolean isNeutered
    ) {
        String part = rawPart == null ? "" : rawPart.trim().toLowerCase();
        List<String> sectionLines = new ArrayList<>();

        switch (part) {
            case "gender" -> sectionLines.add(ChatColor.GRAY + lang.getFormattedRaw(player, "messages.lore-gender", "%value%", genderSymbol));
            case "health" -> sectionLines.add(ChatColor.GRAY + lang.getFormattedRaw(player, "messages.lore-health", "%value%", String.format("%.2f", currentHealth), "%max%", String.format("%.2f", maxHealth)));
            case "speed" -> sectionLines.add(formatStatLoreLine(config, lang, player, true, speed));
            case "jump" -> sectionLines.add(formatStatLoreLine(config, lang, player, false, jump));
            case "growth" -> sectionLines.add(ChatColor.GRAY + lang.getFormattedRaw(player, "messages.lore-growth", "%value%", String.format("%d", growth)));
            case "trait" -> {
                if (trait != null && !trait.isBlank()) {
                    sectionLines.add(ChatColor.GOLD + lang.getFormattedRaw(player, "messages.trait-line", "%trait%", formatTraitName(trait)));
                }
            }
            case "neutered" -> {
                if (isNeutered) {
                    sectionLines.add(ChatColor.DARK_GRAY + lang.getRaw(player, "messages.lore-neutered"));
                }
            }
            case "training" -> {
                String titleLine = TrainingManager.getTrainingTitleLine(data, player);
                if (!titleLine.isEmpty()) {
                    sectionLines.add(titleLine);
                }
            }
            case "riding", "brushing", "feeding" -> {
                String line = TrainingManager.getTrainingCategoryLine(data, part, player);
                if (!line.isEmpty()) {
                    sectionLines.add(line);
                }
            }
            case "blank" -> sectionLines.add("");
            default -> {
                if (part.startsWith("literal:")) {
                    sectionLines.add(lang.parseToString(player, rawPart.substring("literal:".length())));
                }
            }
        }

        return sectionLines;
    }

    private static String formatStatLoreLine(FileConfiguration config, LanguageManager lang, @Nullable Player player, boolean speedStat, double value) {
        boolean blocksMode = "BLOCKS".equalsIgnoreCase(config.getString("stats.display-mode", "RAW"));
        return formatStatLoreLine(lang, player, speedStat, value, blocksMode);
    }

    private static String formatStatLoreLine(LanguageManager lang, @Nullable Player player, boolean speedStat, double value, boolean blocksMode) {
        if (!blocksMode) {
            String formattedValue = String.format("%.4f", value);
            String legacyKey = speedStat ? "messages.lore-speed" : "messages.lore-jump";
            return ChatColor.GRAY + lang.getFormattedRaw(player, legacyKey, "%value%", formattedValue);
        }

        double convertedValue = speedStat ? value * 42.16 : calculateJumpHeight(value);
        String formattedValue = String.format(Locale.US, "%.2f", convertedValue);
        String newKey = speedStat ? "messages.lore-speed-blocks" : "messages.lore-jump-blocks";
        if (lang.getConfig().contains(newKey)) {
            return lang.getFormattedRaw(player, newKey, "%speed%", formattedValue, "%jump%", formattedValue, "%value%", formattedValue);
        }

        String fallback = speedStat ? "Speed: %speed% b/s" : "Jump: %jump% blocks";
        return lang.parseToString(player, fallback.replace(speedStat ? "%speed%" : "%jump%", formattedValue));
    }

    private static double calculateJumpHeight(double jumpStrength) {
        return -0.1817584952 * Math.pow(jumpStrength, 3)
                + 3.689713992 * Math.pow(jumpStrength, 2)
                + 2.128599134 * jumpStrength
                - 0.343930367;
    }

    public static boolean isBetterHorse(Entity entity) {
        if (!(entity instanceof AbstractHorse horse)) return false;
        PersistentDataContainer data = horse.getPersistentDataContainer();
        return data.has(BetterHorseKeys.MOUNT_TYPE, PersistentDataType.STRING)
                || (data.has(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE)
                && data.has(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE)
                && data.has(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE));
    }

    public static boolean isHorseItem(ItemStack itemStack) {
        if (me.luisgamedev.betterhorses.utils.EmptyHorseItems.hasEmptyMarker(itemStack)) return false;
        if (itemStack == null || !itemStack.hasItemMeta()) return false;
        PersistentDataContainer data = itemStack.getItemMeta().getPersistentDataContainer();
        return data.has(BetterHorseKeys.GENDER, PersistentDataType.STRING)
                && (data.has(BetterHorseKeys.MOUNT_TYPE, PersistentDataType.STRING)
                || (data.has(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE)
                && data.has(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE)
                && data.has(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE)));
    }

    /**
     * Repair items written by the old training implementation. Only genetic stat fields
     * and matching generated stat lore change; missing individual size data is also initialized.
     * Equipment, custom lines, and other metadata stay intact.
     * Call while owning the inventory that contains this stack.
     */
    public static boolean normalizeStoredStats(@Nullable ItemStack item, @Nullable Player viewer) {
        if (!isHorseItem(item)) return false;
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer data = meta.getPersistentDataContainer();
        Double previousSize = data.has(BetterHorseKeys.RANDOM_SIZE_MULTIPLIER, PersistentDataType.DOUBLE)
                ? data.get(BetterHorseKeys.RANDOM_SIZE_MULTIPLIER, PersistentDataType.DOUBLE) : null;
        double size = HorseSize.ensure(data, BetterHorses.getInstance().getConfig());
        boolean sizeChanged = previousSize == null || Double.compare(previousSize, size) != 0;
        Double oldHealth = data.get(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE);
        Double oldSpeed = data.get(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE);
        Double oldJump = data.get(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE);
        Double health = HorseStats.stored(data, BetterHorseKeys.HEALTH);
        Double speed = HorseStats.stored(data, BetterHorseKeys.SPEED);
        Double jump = HorseStats.stored(data, BetterHorseKeys.JUMP);
        if (health == null || speed == null || jump == null
                || (health.equals(oldHealth) && speed.equals(oldSpeed) && jump.equals(oldJump))) {
            return sizeChanged && item.setItemMeta(meta);
        }

        double current = HorseStats.storedCurrentHealth(data);
        Double oldCurrent = data.get(BetterHorseKeys.CURRENT_HEALTH, PersistentDataType.DOUBLE);
        if (oldCurrent == null) oldCurrent = oldHealth;
        LanguageManager lang = BetterHorses.getInstance().getLang();
        Map<String, String> replacements = new HashMap<>();
        if (oldHealth != null && oldCurrent != null) {
            replacements.put(ChatColor.GRAY + lang.getFormattedRaw(viewer, "messages.lore-health",
                            "%value%", String.format("%.2f", oldCurrent), "%max%", String.format("%.2f", oldHealth)),
                    ChatColor.GRAY + lang.getFormattedRaw(viewer, "messages.lore-health",
                            "%value%", String.format("%.2f", current), "%max%", String.format("%.2f", health)));
        }
        for (boolean blocks : new boolean[]{false, true}) {
            if (oldSpeed != null) replacements.put(formatStatLoreLine(lang, viewer, true, oldSpeed, blocks),
                    formatStatLoreLine(lang, viewer, true, speed, blocks));
            if (oldJump != null) replacements.put(formatStatLoreLine(lang, viewer, false, oldJump, blocks),
                    formatStatLoreLine(lang, viewer, false, jump, blocks));
        }
        if (meta.hasLore()) {
            List<String> lore = new ArrayList<>();
            for (String line : meta.getLore()) lore.add(replacements.getOrDefault(line, line));
            meta.setLore(lore);
        }
        data.set(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE, health);
        data.set(BetterHorseKeys.CURRENT_HEALTH, PersistentDataType.DOUBLE, current);
        data.set(BetterHorseKeys.SPEED, PersistentDataType.DOUBLE, speed);
        data.set(BetterHorseKeys.JUMP, PersistentDataType.DOUBLE, jump);
        return item.setItemMeta(meta);
    }

    public static void callSpawnEvent(AbstractHorse horse, ItemStack sourceItem, BetterHorseSpawnEvent.SpawnCause cause) {
        BetterHorses.getInstance().debugLog("API_EVENT", "SPAWN", true, "Calling BetterHorseSpawnEvent for " + horse.getUniqueId() + " cause=" + cause + ".");
        Bukkit.getPluginManager().callEvent(new BetterHorseSpawnEvent(horse, sourceItem, cause));
    }

    /** Dispatches the spawn event and returns true when a listener rejects it. */
    public static boolean callCancellableSpawnEvent(AbstractHorse horse, @Nullable ItemStack sourceItem, BetterHorseSpawnEvent.SpawnCause cause) {
        ItemStack snapshot = sourceItem == null ? null : sourceItem.clone();
        BetterHorseSpawnEvent event = new BetterHorseSpawnEvent(horse, snapshot, cause);
        Bukkit.getPluginManager().callEvent(event);
        return event.isCancelled();
    }

    public static boolean callDespawnEvent(AbstractHorse horse, ItemStack resultItem) {
        BetterHorses.getInstance().debugLog("API_EVENT", "DESPAWN", true, "Calling BetterHorseDespawnEvent for " + horse.getUniqueId() + ".");
        BetterHorseDespawnEvent event = new BetterHorseDespawnEvent(horse, resultItem);
        Bukkit.getPluginManager().callEvent(event);
        boolean cancelled = event.isCancelled();
        BetterHorses.getInstance().debugLog("API_EVENT", "DESPAWN_RESULT", !cancelled, "Despawn event cancelled=" + cancelled + ".");
        return cancelled;
    }

    private static String formatTraitName(String raw) {
        LanguageManager lang = BetterHorses.getInstance().getLang();
        String path = "traits." + raw.toLowerCase();

        if (lang.getConfig().contains(path)) {
            return lang.getConfig().getString(path);
        }

        return raw.substring(0, 1).toUpperCase() + raw.substring(1);
    }

    private static Material getHorseItemMaterial() {
        String materialName = BetterHorses.getInstance().getConfig().getString("settings.horse-item", "SADDLE");
        Material material = Material.getMaterial(materialName.toUpperCase());
        if (material == null || !material.isItem()) return Material.SADDLE;
        return material;
    }

    private static void setAttribute(AbstractHorse horse, Attribute attribute, double value) {
        AttributeInstance attr = horse.getAttribute(attribute);
        if (attr != null) {
            attr.setBaseValue(value);
        }
    }
}
