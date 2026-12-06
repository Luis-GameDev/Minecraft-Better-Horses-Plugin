package me.luisgamedev.betterhorses.listeners;

import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.api.events.BetterHorseDespawnEvent;
import me.luisgamedev.betterhorses.api.events.BetterHorseSpawnEvent;
import me.luisgamedev.betterhorses.commands.DespawnCommand;
import me.luisgamedev.betterhorses.commands.RespawnCommand;
import me.luisgamedev.betterhorses.language.LanguageManager;
import me.luisgamedev.betterhorses.utils.HorseItemTransaction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static me.luisgamedev.betterhorses.listeners.HorseItemTransactionRegressionTest.*;
import static me.luisgamedev.betterhorses.listeners.TraitLifecycleRegressionTest.*;
import static org.junit.jupiter.api.Assertions.*;

class EmptyHorseItemTransactionRegressionTest {
    private static void prepare(Fixture f) throws Exception {
        prepareApi(f);
        var global = proxy(io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class, (target, method, args) -> {
            if (method.getName().equals("run")) {
                @SuppressWarnings("unchecked") java.util.function.Consumer<io.papermc.paper.threadedregions.scheduler.ScheduledTask> action =
                        (java.util.function.Consumer<io.papermc.paper.threadedregions.scheduler.ScheduledTask>) args[1];
                Task task = f.addTask(null, 1, 0);
                task.action = () -> action.accept(task.paper);
                return task.paper;
            }
            return zero(method.getReturnType());
        });
        Server initial = Bukkit.getServer();
        Server scheduled = proxy(Server.class, (target, method, args) -> method.getName().equals("getGlobalRegionScheduler") ? global : method.invoke(initial, args));
        field(Bukkit.class, "server").set(null, scheduled);
        field(org.bukkit.plugin.java.JavaPlugin.class, "server").set(f.plugin, scheduled);
        field(LanguageManager.class, "lang").set(f.plugin.language, new YamlConfiguration());
        ItemFactory factory = proxy(ItemFactory.class, (target, method, args) -> switch (method.getName()) {
            case "getItemMeta" -> new Meta().create();
            case "equals" -> equalMeta(args[0], args[1]);
            case "isApplicable" -> true;
            case "updateMaterial" -> args[1];
            case "asMetaFor", "ensureServerConversions" -> args[0];
            default -> zero(method.getReturnType());
        });
        Server original = Bukkit.getServer();
        field(Bukkit.class, "server").set(null, proxy(Server.class, (target, method, args) ->
                method.getName().equals("getItemFactory") ? factory : method.invoke(original, args)));
    }

    private static ItemStack filled(Fixture f) {
        return BetterHorsesAPI.createHorseItem(20, .2, .7, "male", "named", f.player.handle,
                null, false, "none", false, 10, null);
    }

    private static ItemStack empty(Fixture f) {
        f.config.set("empty-horse-items.enabled", true);
        ItemStack item = BetterHorsesAPI.createEmptyHorseItem(f.player.handle);
        assertNotNull(item);
        assertTrue(BetterHorsesAPI.isEmptyHorseItem(item));
        return item;
    }

    @Test void featureDisabledKeepsLegacyCaptureAndRespawnConsumption() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.held = new ItemStack(Material.STONE);
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertFalse(f.horse.valid);
            assertEquals(Material.STONE, f.held.getType());
            assertTrue(BetterHorsesAPI.isHorseItem(inventory.slots.get(1)));
            f.held = inventory.slots.remove(1);
            Actor<Horse> restored = f.actor(Horse.class);
            f.spawnResult = restored;
            assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
            assertTrue(restored.valid);
            assertEquals(0, f.held.getAmount());
        }
    }

    @Test void enabledCaptureRejectsAnUnmarkedVanillaItem() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.config.set("empty-horse-items.enabled", true);
            f.held = new ItemStack(Material.SADDLE);
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertTrue(f.horse.valid);
            assertFalse(BetterHorsesAPI.isHorseItem(f.held));
            assertTrue(inventory.slots.isEmpty());
        }
    }

    @Test void captureFillsTheHeldContainerAndRemovesTheHorseExactlyOnce() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.held = empty(f);
            f.horse.values.put(BetterHorseKeys.GENDER, "male");
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertFalse(f.horse.valid);
            assertEquals(1, f.held.getAmount());
            assertTrue(BetterHorsesAPI.isHorseItem(f.held));
            assertFalse(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertEquals(20D, f.held.getItemMeta().getPersistentDataContainer().get(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE));
            assertTrue(inventory.slots.isEmpty());
        }
    }

    @Test void cancelledCaptureLeavesTheEmptyContainerAndHorseUntouched() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            new Inventory(f);
            f.held = empty(f);
            ItemStack source = f.held.clone();
            hookEvent(event -> { if (event instanceof BetterHorseDespawnEvent e) e.setCancelled(true); });
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertTrue(f.horse.valid);
            assertEquals(source, f.held);
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
        }
    }

    @Test void failedHorseRemovalRestoresTheHeldEmptyContainer() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.held = empty(f);
            ItemStack source = f.held.clone();
            Horse retained = proxy(Horse.class, (target, method, args) ->
                    method.getName().equals("remove") ? null : f.horse.invoke(target, method, args));
            field(Actor.class, "handle").set(f.horse, retained);
            f.player.vehicle = retained;
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertTrue(f.horse.valid);
            assertEquals(source, f.held);
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertTrue(inventory.slots.isEmpty());
        }
    }

    @Test void respawnLeavesOneEmptyContainerWithoutHorsePayload() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            new Inventory(f);
            f.config.set("empty-horse-items.enabled", true);
            f.held = filled(f);
            Actor<Horse> restored = f.actor(Horse.class);
            f.spawnResult = restored;
            assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
            assertTrue(restored.valid);
            assertEquals(1, f.held.getAmount());
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertFalse(BetterHorsesAPI.isHorseItem(f.held));
            PersistentDataContainer data = f.held.getItemMeta().getPersistentDataContainer();
            assertFalse(data.has(BetterHorseKeys.HEALTH));
            assertFalse(data.has(BetterHorseKeys.OWNER));
            assertFalse(data.has(BetterHorseKeys.CHEST_CONTENTS));
        }
    }

    @Test void cancelledSpawnRetainsTheFilledItemInsteadOfReturningAnEmptyOne() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            new Inventory(f);
            f.config.set("empty-horse-items.enabled", true);
            f.held = filled(f);
            ItemStack source = f.held.clone();
            Actor<Horse> restored = f.actor(Horse.class);
            f.spawnResult = restored;
            hookEvent(event -> { if (event instanceof BetterHorseSpawnEvent e) e.setCancelled(true); });
            assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
            assertFalse(restored.valid);
            assertEquals(source, f.held);
            assertTrue(BetterHorsesAPI.isHorseItem(f.held));
            assertFalse(BetterHorsesAPI.isEmptyHorseItem(f.held));
        }
    }

    @Test void stackedEmptyItemsCaptureOneHorseAndRetainTheRemainingContainers() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.held = empty(f);
            f.held.setAmount(3);
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertFalse(f.horse.valid);
            assertTrue(BetterHorsesAPI.isHorseItem(f.held));
            assertEquals(1, f.held.getAmount());
            assertEquals(2, inventory.countEmpty());
        }
    }

    @Test void stackedFilledItemsReturnOneEmptyAndRetainUnspawnedHorseItems() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.config.set("empty-horse-items.enabled", true);
            f.held = filled(f);
            f.held.setAmount(3);
            Actor<Horse> restored = f.actor(Horse.class);
            f.spawnResult = restored;
            assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
            assertTrue(restored.valid);
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertEquals(1, f.held.getAmount());
            assertEquals(2, inventory.countFilled());
        }
    }

    @Test void cancelledRemainderDropAbortsCaptureWithoutChangingTheHand() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            inventory.full = true;
            f.held = empty(f);
            f.held.setAmount(3);
            ItemStack source = f.held.clone();
            org.bukkit.World original = f.world;
            org.bukkit.World world = proxy(org.bukkit.World.class, (target, method, args) ->
                    method.getName().equals("dropItem")
                            ? proxy(Item.class, (item, getter, unused) -> getter.getName().equals("isValid") ? false : zero(getter.getReturnType()))
                            : method.invoke(original, args));
            field(Fixture.class, "world").set(f, world);
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertTrue(f.horse.valid);
            assertEquals(source, f.held);
        }
    }

    @Test void foreignRegionAfterSpawnCallbackCannotReadOrReplaceTheSourceInventory() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            new Inventory(f);
            f.config.set("empty-horse-items.enabled", true);
            f.held = filled(f);
            ItemStack source = f.held.clone();
            Actor<Horse> restored = f.actor(Horse.class);
            f.spawnResult = restored;
            hookEvent(event -> { if (event instanceof BetterHorseSpawnEvent) f.foreign.add(f.player.id); });
            assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
            assertFalse(restored.valid);
            assertEquals(source, f.held);
        }
    }

    @Test void cancelledRespawnRemainderDropRetainsTheFilledStackAndRemovesTheTemporaryHorse() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            inventory.full = true;
            f.config.set("empty-horse-items.enabled", true);
            f.held = filled(f);
            f.held.setAmount(3);
            ItemStack source = f.held.clone();
            Actor<Horse> restored = f.actor(Horse.class);
            f.spawnResult = restored;
            int[] drops = {0};
            org.bukkit.World original = f.world;
            org.bukkit.World world = proxy(org.bukkit.World.class, (target, method, args) -> {
                if (method.getName().equals("dropItem")) {
                    drops[0]++;
                    return proxy(Item.class, (item, getter, unused) ->
                            getter.getName().equals("isValid") ? false : zero(getter.getReturnType()));
                }
                return method.invoke(original, args);
            });
            field(Fixture.class, "world").set(f, world);
            assertTrue(RespawnCommand.spawnHorseFromItem(f.player.handle));
            assertEquals(1, drops[0], "The full inventory must attempt to deliver the unspawned remainder");
            assertFalse(restored.valid);
            assertEquals(source, f.held);
            assertEquals(3, f.held.getAmount());
            assertTrue(BetterHorsesAPI.isHorseItem(f.held));
            assertFalse(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertTrue(inventory.slots.isEmpty());
        }
    }

    @Test void failedHorseRemovalRestoresTheWholeEmptyStackAndRollsBackItsStagedRemainder() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.held = empty(f);
            f.held.setAmount(3);
            ItemStack source = f.held.clone();
            int[] removalAttempts = {0};
            Horse retained = proxy(Horse.class, (target, method, args) -> {
                if (method.getName().equals("remove")) { removalAttempts[0]++; return null; }
                return f.horse.invoke(target, method, args);
            });
            field(Actor.class, "handle").set(f.horse, retained);
            f.player.vehicle = retained;
            assertTrue(DespawnCommand.despawnHorseToItem(f.player.handle));
            assertEquals(1, removalAttempts[0], "Capture must reach source removal before this rollback");
            assertTrue(f.horse.valid);
            assertEquals(source, f.held);
            assertEquals(3, f.held.getAmount());
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertFalse(BetterHorsesAPI.isHorseItem(f.held));
            assertTrue(inventory.slots.isEmpty(), "Rollback must remove the staged two-container remainder");
        }
    }

    @Test void consumingAnEntireChestStackDoesNotReissueDuplicateFilledItems() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            f.config.set("empty-horse-items.enabled", true);
            f.held = filled(f);
            f.held.setAmount(3);
            HorseItemTransaction transaction = HorseItemTransaction.capture(f.plugin, f.player.handle);
            var exchange = transaction.exchange(empty(f), true);
            assertNotNull(exchange);
            exchange.commit();
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertEquals(0, inventory.countFilled());
        }
    }

    @Test void emptyApiRequiresTheFeatureAndRejectsRenamedOrHybridItems() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            assertNull(BetterHorsesAPI.createEmptyHorseItem());
            assertFalse(BetterHorsesAPI.isEmptyHorseItem(new ItemStack(Material.SADDLE)));
            ItemStack item = empty(f);
            assertFalse(BetterHorsesAPI.isHorseItem(item));
            assertNull(BetterHorsesAPI.toHorse(item, f.player.handle));
            ItemMeta meta = item.getItemMeta();
            meta.getPersistentDataContainer().set(BetterHorseKeys.HEALTH, PersistentDataType.DOUBLE, 20D);
            item.setItemMeta(meta);
            assertFalse(BetterHorsesAPI.isEmptyHorseItem(item));
            assertFalse(BetterHorsesAPI.isHorseItem(item));
            assertNull(BetterHorsesAPI.toHorse(item, f.player.handle));
        }
    }

    @Test void rightClickCaptureRequiresTamingAndHonorsNativeOwnershipRestriction() throws Exception {
        for (int scenario = 0; scenario < 4; scenario++) try (Fixture f = new Fixture()) {
            prepare(f);
            new Inventory(f);
            f.held = empty(f);
            f.player.vehicle = null;
            int test = scenario;
            Player other = f.actor(Player.class).handle;
            Horse horse = proxy(Horse.class, (target, method, args) -> switch (method.getName()) {
                case "isTamed" -> test != 0;
                case "getOwner" -> test == 3 ? f.player.handle : other;
                default -> f.horse.invoke(target, method, args);
            });
            field(Actor.class, "handle").set(f.horse, horse);
            f.config.set("settings.restrict-mounting-to-owner", test >= 2);
            HorseItemBlockerListener listener = new HorseItemBlockerListener();
            var event = new org.bukkit.event.player.PlayerInteractEntityEvent(f.player.handle, horse, org.bukkit.inventory.EquipmentSlot.HAND);
            listener.onInteractEntity(event);
            assertFalse(event.isCancelled(), "The blocker must allow the dedicated capture handler");
            listener.onCaptureEmpty(event);
            assertTrue(event.isCancelled());
            boolean captured = test == 1 || test == 3;
            assertEquals(!captured, f.horse.valid);
            assertEquals(captured, BetterHorsesAPI.isHorseItem(f.held));
            assertEquals(!captured, BetterHorsesAPI.isEmptyHorseItem(f.held));
        }
    }

    @Test void protectionCancelledRightClickNeverCapturesOrConsumesTheContainer() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            new Inventory(f);
            f.held = empty(f);
            ItemStack source = f.held.clone();
            var event = new org.bukkit.event.player.PlayerInteractEntityEvent(f.player.handle, f.horse.handle, org.bukkit.inventory.EquipmentSlot.HAND);
            event.setCancelled(true);
            new HorseItemBlockerListener().onCaptureEmpty(event);
            assertTrue(f.horse.valid);
            assertEquals(source, f.held);
        }
    }

    @Test void emptyCommandAndCompletionAreAvailableOnlyWhenEnabled() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Inventory inventory = new Inventory(f);
            var command = new me.luisgamedev.betterhorses.commands.CustomHorseCommand();
            var completion = new me.luisgamedev.betterhorses.commands.HorseCreateTabCompleter();
            assertFalse(completion.onTabComplete(f.player.handle, null, "horsecreate", new String[]{"e"}).contains("empty"));
            command.onCommand(f.player.handle, null, "horsecreate", new String[]{"empty"});
            assertTrue(inventory.slots.isEmpty());
            f.config.set("empty-horse-items.enabled", true);
            assertTrue(completion.onTabComplete(f.player.handle, null, "horsecreate", new String[]{"e"}).contains("empty"));
            command.onCommand(f.player.handle, null, "horsecreate", new String[]{"empty"});
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(f.held));
            assertEquals(1, f.held.getAmount());
            f.config.set("empty-horse-items.enabled", false);
            assertFalse(completion.onTabComplete(f.player.handle, null, "horsecreate", new String[]{"e"}).contains("empty"));
        }
    }

    @Test void deathDropDefaultsToOneEmptyAndCanBeDisabled() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            EmptyHorseItemListener listener = new EmptyHorseItemListener(f.plugin);
            var disabled = new org.bukkit.event.entity.EntityDeathEvent(f.horse.handle, proxy(org.bukkit.damage.DamageSource.class, (target, method, args) -> zero(method.getReturnType())), new ArrayList<>());
            listener.onDeath(disabled);
            assertTrue(disabled.getDrops().isEmpty());
            f.config.set("empty-horse-items.enabled", true);
            var enabled = new org.bukkit.event.entity.EntityDeathEvent(f.horse.handle, proxy(org.bukkit.damage.DamageSource.class, (target, method, args) -> zero(method.getReturnType())), new ArrayList<>());
            listener.onDeath(enabled);
            assertEquals(1, enabled.getDrops().size());
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(enabled.getDrops().getFirst()));
            f.config.set("empty-horse-items.drop-on-death", false);
            var off = new org.bukkit.event.entity.EntityDeathEvent(f.horse.handle, proxy(org.bukkit.damage.DamageSource.class, (target, method, args) -> zero(method.getReturnType())), new ArrayList<>());
            listener.onDeath(off);
            assertTrue(off.getDrops().isEmpty());
        }
    }

    @Test void configuredRecipeIsRegisteredReplacedAndRemovedByFeatureReloads() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            Map<org.bukkit.NamespacedKey, org.bukkit.inventory.Recipe> recipes = new HashMap<>();
            Server original = Bukkit.getServer();
            field(Bukkit.class, "server").set(null, proxy(Server.class, (target, method, args) -> switch (method.getName()) {
                case "addRecipe" -> {
                    var recipe = (org.bukkit.inventory.Recipe) args[0];
                    recipes.put(((org.bukkit.Keyed) recipe).getKey(), recipe); yield true;
                }
                case "removeRecipe" -> recipes.remove(args[0]) != null;
                default -> method.invoke(original, args);
            }));
            f.config.set("empty-horse-items.enabled", true);
            f.config.set("empty-horse-items.recipe.shape", List.of(" L ", "LSL", " L "));
            f.config.set("empty-horse-items.recipe.ingredients.L", "LEATHER");
            f.config.set("empty-horse-items.recipe.ingredients.S", "SADDLE");
            EmptyHorseItemListener listener = new EmptyHorseItemListener(f.plugin);
            listener.start();
            f.advance(1);
            assertEquals(1, recipes.size());
            assertTrue(BetterHorsesAPI.isEmptyHorseItem(recipes.values().iterator().next().getResult()));
            f.config.set("empty-horse-items.recipe.shape", List.of("  ", "x"));
            listener.reload();
            f.advance(1);
            assertTrue(recipes.isEmpty(), "Invalid recipes must remove the prior registered recipe");
            f.config.set("empty-horse-items.recipe.shape", List.of("S"));
            listener.reload();
            f.advance(1);
            assertEquals(1, recipes.size());
            f.config.set("empty-horse-items.enabled", false);
            listener.reload();
            f.advance(1);
            assertTrue(recipes.isEmpty());
            listener.shutdown();
        }
    }

    public static class EmptyLanguage extends LanguageManager {
        Runnable callback;
        public EmptyLanguage() { super(null, null); }
        @Override protected String parsePlaceholders(org.bukkit.OfflinePlayer player, String text) {
            if (callback != null) callback.run();
            return text.replace("%player_name%", player == null ? "Server" : "Rider");
        }
    }

    @Test void craftingPlaceholderHandoffNeverTouchesAForeignInventory() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            ItemStack result = empty(f);
            var recipe = new org.bukkit.inventory.ShapedRecipe(new NamespacedKey(f.plugin, "empty_horse_item"), result);
            var writes = new java.util.concurrent.atomic.AtomicInteger();
            var inventory = proxy(org.bukkit.inventory.CraftingInventory.class, (target, method, args) -> {
                assertFalse(f.foreign.contains(f.player.id), "crafting inventory accessed after leaving the owning region");
                return switch (method.getName()) {
                    case "getRecipe" -> recipe;
                    case "getMatrix" -> new ItemStack[9];
                    case "setResult" -> { writes.incrementAndGet(); yield null; }
                    default -> zero(method.getReturnType());
                };
            });
            var view = new org.bukkit.inventory.InventoryView() {
                @Override public org.bukkit.inventory.Inventory getTopInventory() { return inventory; }
                @Override public org.bukkit.inventory.Inventory getBottomInventory() { return inventory; }
                @Override public org.bukkit.entity.HumanEntity getPlayer() { return f.player.handle; }
                @Override public org.bukkit.event.inventory.InventoryType getType() { return org.bukkit.event.inventory.InventoryType.CRAFTING; }
                @Override public String getTitle() { return "Crafting"; }
                @Override public String getOriginalTitle() { return "Crafting"; }
                @Override public void setTitle(String title) { }
            };
            EmptyHorseItemListener listener = new EmptyHorseItemListener(f.plugin);
            field(EmptyHorseItemListener.class, "registered").setBoolean(listener, true);
            var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
            EmptyLanguage language = (EmptyLanguage) unsafe.allocateInstance(EmptyLanguage.class);
            initializeParser(language);
            var config = new YamlConfiguration();
            config.set("messages.empty-horse-item-name", "<gold>Container %player_name%</gold>");
            field(LanguageManager.class, "lang").set(language, config);
            language.callback = () -> f.foreign.add(f.player.id);
            f.plugin.language = language;
            var event = new org.bukkit.event.inventory.PrepareItemCraftEvent(inventory, view, false);

            assertDoesNotThrow(() -> listener.onPrepareCraft(event));
            assertTrue(f.foreign.contains(f.player.id), "the formatting callback must actually transfer ownership");
            assertEquals(0, writes.get(), "a cancelled formatting result must not clear a foreign inventory");
            // Later handlers on the same event must also avoid an already foreign inventory.
            assertDoesNotThrow(() -> listener.onPrepareCraft(event));
            assertDoesNotThrow(() -> new HorseItemBlockerListener().onPrepareCraft(event));
            assertEquals(0, writes.get());
        }
    }

    @Test void emptyItemTextUsesTheExistingAdventureAndPlaceholderPipeline() throws Exception {
        try (Fixture f = new Fixture()) {
            prepare(f);
            var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
            EmptyLanguage language = (EmptyLanguage) unsafe.allocateInstance(EmptyLanguage.class);
            initializeParser(language);
            var config = new YamlConfiguration();
            config.set("messages.empty-horse-item-name", "<gold>Container %player_name%</gold>");
            config.set("messages.empty-horse-item-lore", List.of("&7For %player_name%"));
            field(LanguageManager.class, "lang").set(language, config);
            f.plugin.language = language;
            f.config.set("empty-horse-items.enabled", true);
            ItemStack item = BetterHorsesAPI.createEmptyHorseItem(f.player.handle);
            assertNotNull(item);
            assertTrue(item.getItemMeta().getDisplayName().contains("Container Rider"));
            assertFalse(item.getItemMeta().getDisplayName().contains("<gold>"));
            assertTrue(item.getItemMeta().getLore().getFirst().contains("For Rider"));
        }
    }

    private static final class Inventory {
        private final Fixture f;
        private final Map<Integer, ItemStack> slots = new HashMap<>();
        private boolean full;
        private final PlayerInventory handle;

        private Inventory(Fixture f) throws Exception {
            this.f = f;
            handle = proxy(PlayerInventory.class, this::invoke);
            Player wrapped = proxy(Player.class, (target, method, args) ->
                    method.getName().equals("getInventory") ? handle : f.player.invoke(target, method, args));
            field(Actor.class, "handle").set(f.player, wrapped);
        }

        private Object invoke(Object target, Method method, Object[] args) {
            assertFalse(f.foreign.contains(f.player.id), "inventory accessed outside the player's owning region");
            return switch (method.getName()) {
                case "getHeldItemSlot" -> 0;
                case "getItemInMainHand" -> f.held == null ? new ItemStack(Material.AIR) : f.held;
                case "setItemInMainHand" -> { f.held = (ItemStack) args[0]; yield null; }
                case "getItem" -> (Integer) args[0] == 0 ? f.held : slots.get((Integer) args[0]);
                case "setItem" -> { if ((Integer) args[0] == 0) f.held = (ItemStack) args[1]; else if (args[1] == null) slots.remove((Integer) args[0]); else slots.put((Integer) args[0], (ItemStack) args[1]); yield null; }
                case "firstEmpty" -> {
                    if (full) yield -1;
                    if (f.held == null || f.held.getType() == Material.AIR || f.held.getAmount() == 0) yield 0;
                    int slot = 1;
                    while (slot < 36 && slots.containsKey(slot)) slot++;
                    yield slot < 36 ? slot : -1;
                }
                default -> zero(method.getReturnType());
            };
        }

        private int countEmpty() { return slots.values().stream().filter(BetterHorsesAPI::isEmptyHorseItem).mapToInt(ItemStack::getAmount).sum(); }
        private int countFilled() { return slots.values().stream().filter(BetterHorsesAPI::isHorseItem).mapToInt(ItemStack::getAmount).sum(); }
    }

    private static boolean equalMeta(Object first, Object second) {
        if (first == second) return true;
        if (first == null || second == null || !Proxy.isProxyClass(first.getClass()) || !Proxy.isProxyClass(second.getClass())) return false;
        if (!(Proxy.getInvocationHandler(first) instanceof Meta a) || !(Proxy.getInvocationHandler(second) instanceof Meta b)) return false;
        return a.values.equals(b.values) && a.properties.equals(b.properties);
    }

    private static final class Meta implements InvocationHandler {
        private final Map<NamespacedKey, Object> values;
        private final Map<String, Object> properties;
        private final PersistentDataContainer data;

        private Meta() { this(new HashMap<>(), new HashMap<>()); }
        private Meta(Map<NamespacedKey, Object> values, Map<String, Object> properties) {
            this.values = values;
            this.properties = properties;
            data = proxy(PersistentDataContainer.class, (target, method, args) -> switch (method.getName()) {
                case "has" -> values.containsKey(args[0]) && (args.length == 1 || ((PersistentDataType<?, ?>) args[1]).getComplexType().isInstance(values.get(args[0])));
                case "get" -> values.get(args[0]);
                case "getOrDefault" -> values.getOrDefault(args[0], args[2]);
                case "getKeys" -> Set.copyOf(values.keySet());
                case "set" -> { values.put((NamespacedKey) args[0], args[2]); yield null; }
                case "remove" -> { values.remove(args[0]); yield null; }
                default -> zero(method.getReturnType());
            });
        }
        private ItemMeta create() { return proxy(ItemMeta.class, this); }
        @Override public Object invoke(Object target, Method method, Object[] args) {
            return switch (method.getName()) {
                case "getPersistentDataContainer" -> data;
                case "clone" -> new Meta(new HashMap<>(values), new HashMap<>(properties)).create();
                case "setDisplayName" -> { properties.put("name", args[0]); yield null; }
                case "getDisplayName" -> properties.get("name");
                case "hasDisplayName" -> properties.containsKey("name");
                case "setLore" -> { properties.put("lore", args[0] == null ? null : new ArrayList<>((List<?>) args[0])); yield null; }
                case "getLore" -> properties.get("lore");
                case "hasLore" -> properties.get("lore") != null;
                case "equals" -> equalMeta(target, args[0]);
                case "hashCode" -> values.hashCode() * 31 + properties.hashCode();
                default -> zero(method.getReturnType());
            };
        }
    }
}
