package me.luisgamedev.betterhorses.commands;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.language.LanguageManager;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import me.luisgamedev.betterhorses.utils.HorseDataValidator;
import me.luisgamedev.betterhorses.utils.EmptyHorseItems;
import me.luisgamedev.betterhorses.utils.HorseItemTransaction;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public class CustomHorseCommand implements CommandExecutor {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player && !WorldAccessPolicy.isEnabled(player.getWorld())) return true;
        BetterHorses plugin = BetterHorses.getInstance();
        LanguageManager lang = plugin.getLang();
        plugin.debugLog("HORSE_CREATE", "RECEIVED", true, "Sender=" + sender.getName() + ", args=" + args.length + ".");

        if (!(sender instanceof Player player)) {
            lang.send(sender, "messages.only-players");
            plugin.debugLog("HORSE_CREATE", "PLAYER_REQUIRED", false, "Non-player sender attempted /horsecreate.");
            return true;
        }

        if (!player.hasPermission("betterhorses.create")) {
            lang.sendFormatted(player, "messages.insufficient-permission", "%command%", "/horsecreate");
            plugin.debugLog("HORSE_CREATE", "PERMISSION", false, "Player " + player.getName() + " lacks betterhorses.create.");
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("empty")
                && EmptyHorseItems.isEnabled(plugin.getConfig())) {
            if (args.length != 1) {
                lang.send(player, "messages.empty-horse-item-usage");
                return true;
            }
            ItemStack empty = BetterHorsesAPI.createEmptyHorseItem(player);
            if (empty == null || !canCreateEmpty(plugin, player)) return true;
            HorseItemTransaction.Delivery delivery = HorseItemTransaction.stage(plugin, player, empty);
            if (delivery == null) {
                if (HorseItemTransaction.ready(plugin, player)) lang.send(player, "messages.cant-create-empty-horse-item");
                return true;
            }
            if (!canCreateEmpty(plugin, player)) {
                delivery.rollback();
                return true;
            }
            delivery.commit();
            lang.send(player, "messages.empty-horse-item-created");
            return true;
        }

        if (args.length < 3) {
            lang.send(player, "messages.horsecreate-usage");
            if (EmptyHorseItems.isEnabled(plugin.getConfig())) lang.send(player, "messages.empty-horse-item-usage");
            plugin.debugLog("HORSE_CREATE", "USAGE", false, "Player " + player.getName() + " provided too few arguments.");
            return true;
        }

        try {
            double health = Double.parseDouble(args[0]);
            double speed = Double.parseDouble(args[1]);
            double jump = Double.parseDouble(args[2]);
            String genderArg = optionalArgument(args, 3);
            String nameArg = optionalArgument(args, 4);
            String traitArg = optionalArgument(args, 5);
            String growthArg = optionalArgument(args, 6);
            String mountTypeArg = optionalArgument(args, 7);
            String neuteredArg = optionalArgument(args, 8);
            String gender = genderArg == null ? (Math.random() < 0.5 ? "male" : "female") : genderArg.toLowerCase(Locale.ROOT);
            String name = nameArg == null ? lang.getRaw("messages.horse") : nameArg;
            String trait = traitArg == null ? null : traitArg.toLowerCase(Locale.ROOT);
            int growthStage = growthArg == null ? 10 : Integer.parseInt(growthArg);
            boolean isNeutered = neuteredArg != null && Boolean.parseBoolean(neuteredArg);

            if (!HorseDataValidator.isValid(health, health, speed, jump, gender, growthStage)) {
                lang.send(player, "messages.invalid-number-format");
                return true;
            }

            FileConfiguration config = BetterHorses.getInstance().getConfig();

            SupportedMountType mountType = mountTypeArg == null ? SupportedMountType.HORSE : SupportedMountType.fromUserInput(mountTypeArg).orElse(null);
            if (mountType == null) {
                lang.sendFormatted(player, "messages.invalid-mount-type", "%types%", getEnabledMountTypes(config));
                plugin.debugLog("HORSE_CREATE", "MOUNT_TYPE", false, "Invalid mount type input: " + mountTypeArg);
                return true;
            }

            if (!mountType.isEnabled(config)) {
                lang.send(player, "messages.mount-type-disabled");
                plugin.debugLog("HORSE_CREATE", "MOUNT_TYPE", false, "Disabled mount type requested: " + mountType.getEntityType());
                return true;
            }

            String validatedTrait = trait;

            if (trait != null && !trait.equalsIgnoreCase("none")) {
                if (!config.getBoolean("traits.enabled", false)) {
                    lang.send(player, "messages.traits-disabled");
                    plugin.debugLog("HORSE_CREATE", "TRAIT", false, "Trait requested while traits are disabled.");
                    return true;
                }

                ConfigurationSection traitSection = config.getConfigurationSection("traits." + trait);
                if (traitSection == null || !traitSection.getBoolean("enabled", false)) {
                    lang.send(player, "messages.traits-error");
                    plugin.debugLog("HORSE_CREATE", "TRAIT", false, "Invalid or disabled trait requested: " + trait);
                    return true;
                }

                validatedTrait = trait;
            }

            Inventory target = player.getInventory();
            BetterHorsesAPI.createHorseItem(health, speed, jump, gender, name, player, target, true, validatedTrait, isNeutered, growthStage, mountType);
            plugin.debugLog("HORSE_CREATE", "COMPLETE", true, "Created item for " + player.getName() + " with mount=" + mountType.getEntityType() + ", trait=" + validatedTrait + ".");
            return true;

        } catch (IllegalArgumentException e) {
            lang.send(player, "messages.invalid-number-format");
            plugin.debugLog("HORSE_CREATE", "PARSE", false, "Invalid numeric argument from " + player.getName() + ": " + e.getMessage());
            return true;
        }
    }

    private static boolean canCreateEmpty(BetterHorses plugin, Player player) {
        return HorseItemTransaction.ready(plugin, player) && player.hasPermission("betterhorses.create")
                && EmptyHorseItems.isEnabled(plugin.getConfig());
    }

    /** A null placeholder occupies its optional position while using the omitted value's default. */
    private static String optionalArgument(String[] args, int index) {
        return args.length <= index || "null".equalsIgnoreCase(args[index]) ? null : args[index];
    }

    private String getEnabledMountTypes(FileConfiguration config) {
        List<String> enabled = Arrays.stream(SupportedMountType.values())
                .filter(type -> type.isEnabled(config))
                .map(type -> type.getEntityType().name().toLowerCase())
                .collect(Collectors.toList());
        return String.join(", ", enabled);
    }
}
