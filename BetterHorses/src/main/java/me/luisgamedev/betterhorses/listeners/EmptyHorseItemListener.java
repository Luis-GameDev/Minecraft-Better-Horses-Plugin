package me.luisgamedev.betterhorses.listeners;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.commands.HorseCommandHelp;
import me.luisgamedev.betterhorses.utils.EmptyHorseItems;
import me.luisgamedev.betterhorses.utils.HorseItemTransaction;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Owns the optional empty-item recipe, command help, and death drops. */
public final class EmptyHorseItemListener implements Listener {
    private final BetterHorses plugin;
    private final NamespacedKey recipeKey;
    private volatile boolean started;
    private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
    private volatile boolean registered;
    private volatile int recipeAmount = 1;
    private String baseCreateUsage;

    public EmptyHorseItemListener(BetterHorses plugin) {
        this.plugin = plugin;
        recipeKey = new NamespacedKey(plugin, "empty_horse_item");
    }

    public void start() {
        if (started) return;
        started = true;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        reload();
    }

    public void reload() {
        long expected = revision.incrementAndGet();
        plugin.scheduler().global(ignored -> {
            if (started && revision.get() == expected) reloadOwned();
        });
    }

    private void reloadOwned() {
        Bukkit.removeRecipe(recipeKey);
        registered = false;
        updateCreateUsage();
        FileConfiguration config = plugin.getConfig();
        if (!EmptyHorseItems.isEnabled(config) || !config.getBoolean("empty-horse-items.recipe.enabled", true)) return;
        try {
            List<String> shape = config.getStringList("empty-horse-items.recipe.shape");
            validateShape(shape);
            Set<Character> needed = new HashSet<>();
            for (String row : shape) for (char symbol : row.toCharArray()) if (symbol != ' ') needed.add(symbol);
            if (needed.isEmpty()) throw new IllegalArgumentException("shape must contain an ingredient");
            ConfigurationSection ingredients = config.getConfigurationSection("empty-horse-items.recipe.ingredients");
            if (ingredients == null) throw new IllegalArgumentException("ingredients section is missing");
            ItemStack result = BetterHorsesAPI.createEmptyHorseItem();
            if (result == null) return;
            recipeAmount = config.getInt("empty-horse-items.recipe.result-amount", 1);
            if (recipeAmount < 1 || recipeAmount > result.getMaxStackSize()) {
                throw new IllegalArgumentException("result-amount must be between 1 and " + result.getMaxStackSize());
            }
            result.setAmount(recipeAmount);
            ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
            recipe.shape(shape.toArray(String[]::new));
            for (char symbol : needed) {
                String value = ingredients.getString(String.valueOf(symbol));
                Material material = value == null ? null : Material.matchMaterial(value);
                if (material == null || material.isAir() || !material.isItem()) {
                    throw new IllegalArgumentException("invalid material for ingredient '" + symbol + "': " + value);
                }
                recipe.setIngredient(symbol, material);
            }
            registered = Bukkit.addRecipe(recipe);
            if (!registered) plugin.getLogger().warning("Could not register empty-horse-items.recipe; its key is already in use.");
        } catch (IllegalArgumentException failure) {
            plugin.getLogger().warning("Invalid empty-horse-items.recipe: " + failure.getMessage());
        }
    }

    private static void validateShape(List<String> shape) {
        if (shape.isEmpty() || shape.size() > 3) throw new IllegalArgumentException("shape must have one to three rows");
        int width = shape.getFirst().length();
        if (width < 1 || width > 3 || shape.stream().anyMatch(row -> row.length() != width)) {
            throw new IllegalArgumentException("shape rows must have the same width, between one and three characters");
        }
    }

    private void updateCreateUsage() {
        PluginCommand command = plugin.getCommand("horsecreate");
        if (command == null) return;
        if (baseCreateUsage == null) baseCreateUsage = command.getUsage();
        String usage = baseCreateUsage;
        if (EmptyHorseItems.isEnabled(plugin.getConfig())) usage += "\n/horsecreate empty";
        HorseCommandHelp.updateUsage(command, plugin.getServer().getHelpMap(), usage);
    }

    public void shutdown() {
        started = false;
        revision.incrementAndGet();
        Bukkit.removeRecipe(recipeKey);
        registered = false;
        HandlerList.unregisterAll(this);
    }

    private boolean isOurRecipe(Recipe recipe) {
        return recipe instanceof Keyed keyed && recipeKey.equals(keyed.getKey());
    }

    private boolean recipeEnabled(Player player) {
        return registered && EmptyHorseItems.isEnabled(plugin.getConfig())
                && plugin.getConfig().getBoolean("empty-horse-items.recipe.enabled", true)
                && HorseItemTransaction.ready(plugin, player);
    }

    private boolean unsafeIngredients(ItemStack[] matrix) {
        for (ItemStack item : matrix) if (BetterHorsesAPI.isHorseItem(item) || EmptyHorseItems.hasEmptyMarker(item)) return true;
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player) || !HorseItemTransaction.owned(player)) return;
        if (!isOurRecipe(event.getRecipe())) return;
        if (unsafeIngredients(event.getInventory().getMatrix()) || !recipeEnabled(player)) {
            event.getInventory().setResult(null);
            return;
        }
        ItemStack result = BetterHorsesAPI.createEmptyHorseItem(player);
        // Placeholder expansions may move the player to another Folia region.
        if (!HorseItemTransaction.owned(player)) return;
        if (result == null || !recipeEnabled(player) || !isOurRecipe(event.getRecipe())) {
            event.getInventory().setResult(null);
            return;
        }
        result.setAmount(recipeAmount);
        event.getInventory().setResult(result);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!HorseItemTransaction.owned(player)) { event.setCancelled(true); return; }
        if (!isOurRecipe(event.getRecipe())) return;
        if (unsafeIngredients(event.getInventory().getMatrix()) || !recipeEnabled(player)
                || !BetterHorsesAPI.isEmptyHorseItem(event.getCurrentItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof AbstractHorse horse) || !HorseItemTransaction.owned(horse) || !plugin.isEnabled()
                || !EmptyHorseItems.isEnabled(plugin.getConfig())
                || !plugin.getConfig().getBoolean("empty-horse-items.drop-on-death", true)
                || !WorldAccessPolicy.isEnabled(horse.getWorld())) return;
        SupportedMountType type = SupportedMountType.fromEntity(horse).orElse(null);
        if (type == null || !type.isEnabled(plugin.getConfig())) return;
        // A death may run away from the owner's player thread on Folia. Global text
        // has no player PlaceholderAPI context; command and crafting output does.
        ItemStack item = BetterHorsesAPI.createEmptyHorseItem();
        if (item != null && EmptyHorseItems.isEnabled(plugin.getConfig())
                && plugin.getConfig().getBoolean("empty-horse-items.drop-on-death", true)) event.getDrops().add(item);
    }
}
