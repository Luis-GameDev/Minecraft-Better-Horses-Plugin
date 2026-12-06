package me.luisgamedev.betterhorses.commands;

import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import me.luisgamedev.betterhorses.utils.EmptyHorseItems;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class HorseCreateTabCompleter implements TabCompleter {

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (sender instanceof org.bukkit.entity.Player player && !WorldAccessPolicy.isEnabled(player.getWorld())) return List.of();
        if (!sender.hasPermission("betterhorses.create")) {
            return Collections.emptyList();
        }
        if (args.length == 0 || (args.length > 1 && args[0].equalsIgnoreCase("empty"))) return List.of();

        List<String> suggestions = new ArrayList<>();

        switch (args.length) {
            case 1 -> {
                suggestions.addAll(List.of("20", "50", "100"));
                if (EmptyHorseItems.isEnabled(BetterHorses.getInstance().getConfig())) suggestions.add("empty");
            }
            case 2 -> suggestions.addAll(List.of("0.4", "0.5", "0.6", "0.7"));
            case 3 -> suggestions.addAll(List.of("0.6", "0.8", "1.0"));
            case 4 -> suggestions.addAll(List.of("male", "female"));
            case 5 -> suggestions.add("Name");
            case 6 -> {
                ConfigurationSection traits = BetterHorses.getInstance().getConfig().getConfigurationSection("traits");
                if (traits != null) {
                    Set<String> keys = traits.getKeys(false);
                    for (String key : keys) {
                        if (!key.equalsIgnoreCase("enabled") && traits.getBoolean(key + ".enabled", false)) {
                            suggestions.add(key.toLowerCase());
                        }
                    }
                }
                suggestions.add("none");
            }
            case 7 -> suggestions.addAll(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
            case 8 -> {
                FileConfiguration config = BetterHorses.getInstance().getConfig();
                for (SupportedMountType type : SupportedMountType.values()) {
                    if (type.isEnabled(config)) {
                        suggestions.add(type.getEntityType().name().toLowerCase());
                    }
                }
            }
            case 9 -> {
                suggestions.addAll(List.of("false", "true"));
            }
            default -> {
                return Collections.emptyList();
            }
        }

        if (args.length >= 4 && args.length <= 9) suggestions.add("null");

        String lastArg = args[args.length - 1].toLowerCase(Locale.ROOT);
        suggestions.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(lastArg));
        return suggestions;
    }
}
