package me.luisgamedev.betterhorses.tasks;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorse;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Donkey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Horse;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventException;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class TraitParticleTaskTest {
    @Test void recurringWorkSkipsUntraitedDisabledAndUnknownMountsWithoutScanningTheWorld() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount untraited = f.mount(null);
            Mount disabled = f.mount("hellmare");
            Mount unknown = f.mount("unknown-trait");
            f.config.set("traits.unknown-trait.enabled", true);
            Mount eligible = f.mount("dashboost");
            f.task.start();
            untraited.reads = disabled.reads = unknown.reads = eligible.reads = 0;
            f.worldScans = 0;
            f.task.run();
            f.task.run();
            assertEquals(0, untraited.reads);
            assertEquals(0, disabled.reads);
            assertEquals(0, unknown.reads);
            assertEquals(0, f.worldScans);
            assertEquals(2, f.particles.size());
            assertEquals(1, f.activeTimers());
            assertTrue(eligible.reads > 0);
        }
    }

    @Test void everySupportedIndicatorKeepsItsParticleAmountOffsetsAndHeight() throws Exception {
        for (Indicator indicator : List.of(
                new Indicator("skyburst", Particle.CLOUD, 1, .3, .1, .3),
                new Indicator("hellmare", Particle.FLAME, 4, .3, .1, .3),
                new Indicator("ghosthorse", Particle.SMOKE, 4, .25, .2, .25),
                new Indicator("dashboost", Particle.SWEEP_ATTACK, 2, .2, .1, .2),
                new Indicator("revenantcurse", Particle.SOUL, 3, .25, .3, .25),
                new Indicator("frosthooves", Particle.SNOWFLAKE, 3, .3, .1, .3),
                new Indicator("kickback", Particle.CRIT, 2, .25, .2, .25),
                new Indicator("featherhooves", Particle.CLOUD, 2, .2, .3, .2),
                new Indicator("fireheart", Particle.LAVA, 2, .2, .1, .2),
                new Indicator("heavenhooves", Particle.GLOW, 2, .2, .3, .2))) {
            try (Fixture f = new Fixture()) {
                f.config.set("traits." + indicator.trait() + ".enabled", true);
                f.mount(indicator.trait());
                f.task.start();
                f.task.run();
                assertEquals(1, f.particles.size(), indicator.trait());
                Burst burst = f.particles.getFirst();
                assertEquals(indicator.particle(), burst.particle(), indicator.trait());
                assertEquals(indicator.amount(), burst.amount(), indicator.trait());
                assertEquals(indicator.dx(), burst.dx(), 1e-12);
                assertEquals(indicator.dy(), burst.dy(), 1e-12);
                assertEquals(indicator.dz(), burst.dz(), 1e-12);
                assertEquals(.01D, burst.speed(), 1e-12);
                assertEquals(10D, burst.location().getX(), 1e-12);
                assertEquals(65.2D, burst.location().getY(), 1e-12);
                assertEquals(20D, burst.location().getZ(), 1e-12);
            }
        }
    }

    @Test void apiTraitChangesActivateAndStopTheTimerWithoutAnEntityScan() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount mount = f.mount(null);
            f.task.start();
            f.worldScans = 0;
            assertEquals(0, f.activeTimers());
            BetterHorse api = new BetterHorse(mount.horse);
            api.setTrait("DASHBOOST");
            assertEquals(1, f.activeTimers());
            f.task.run();
            assertEquals(Particle.SWEEP_ATTACK, f.particles.getFirst().particle());
            api.setTrait(null);
            assertEquals(0, f.activeTimers());
            mount.reads = 0;
            f.task.run();
            assertEquals(0, mount.reads);
            assertEquals(1, f.particles.size());
            assertEquals(0, f.worldScans);
        }
    }

    @Test void loadsAndSpawnsAreCoalescedAndUnloadingCancelsPendingRegistration() throws Exception {
        try (Fixture f = new Fixture()) {
            f.task.start();
            Mount mount = f.mount("dashboost");
            f.task.onEntitiesLoaded(new EntitiesLoadEvent(f.chunk, List.of(mount.horse)));
            f.task.onSpawn(new EntitySpawnEvent(mount.horse));
            assertEquals(1, f.pendingCallbacks());
            f.task.onEntitiesUnloaded(new EntitiesUnloadEvent(f.chunk, List.of(mount.horse)));
            f.runDeferred();
            assertEquals(0, f.activeTimers());
            mount.reads = 0;
            f.task.run();
            assertEquals(0, mount.reads);
            f.task.onEntitiesLoaded(new EntitiesLoadEvent(f.chunk, List.of(mount.horse)));
            f.runDeferred();
            assertEquals(1, f.activeTimers());
            f.task.run();
            assertEquals(1, f.particles.size());
            f.task.onEntitiesUnloaded(new EntitiesUnloadEvent(f.chunk, List.of(mount.horse)));
            assertEquals(0, f.activeTimers());
            mount.reads = 0;
            f.task.run();
            assertEquals(0, mount.reads);
        }
    }

    @Test void removalAndInvalidationStopTrackingAndTheLastHorseStopsTheTimer() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount first = f.mount("dashboost");
            Mount second = f.mount("dashboost");
            f.task.start();
            assertEquals(1, f.activeTimers());
            f.task.forget(first.horse);
            first.reads = 0;
            second.valid = false;
            f.task.run();
            assertEquals(0, first.reads);
            assertEquals(0, f.activeTimers());
            assertTrue(f.particles.isEmpty());
            second.reads = 0;
            f.task.run();
            assertEquals(0, second.reads);
        }
    }

    @Test void configurationReloadUpdatesTheCachedParticleAndDisablingCancelsAllWork() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount mount = f.mount("dashboost");
            f.config.set("traits.dashboost.particle", "CLOUD");
            f.task.start();
            f.task.run();
            assertEquals(Particle.CLOUD, f.particles.getLast().particle());
            f.config.set("traits.dashboost.particle", "FLAME");
            f.task.run();
            assertEquals(Particle.CLOUD, f.particles.getLast().particle(), "particle lookup is cached until reload");
            f.task.reload();
            f.task.run();
            assertEquals(Particle.FLAME, f.particles.getLast().particle());
            f.config.set("settings.trait-particle-indicator", false);
            f.task.reload();
            assertEquals(0, f.activeTimers());
            mount.reads = 0;
            f.worldScans = 0;
            f.task.run();
            assertEquals(0, mount.reads);
            assertEquals(0, f.worldScans);
            f.config.set("settings.trait-particle-indicator", true);
            f.task.reload();
            assertEquals(1, f.activeTimers());
            f.config.set("traits.enabled", false);
            f.task.reload();
            assertEquals(0, f.activeTimers());
        }
    }

    @Test void shutdownCancelsTimersAndDeferredLoadsAndStaleCallbacksCannotEmit() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount tracked = f.mount("dashboost");
            f.task.start();
            Mount pending = f.mount("dashboost");
            f.task.onEntitiesLoaded(new EntitiesLoadEvent(f.chunk, List.of(pending.horse)));
            List<Scheduled> callbacks = List.copyOf(f.scheduled);
            f.task.shutdown();
            assertEquals(0, f.activeTimers());
            assertEquals(0, f.pendingCallbacks());
            tracked.reads = pending.reads = 0;
            for (Scheduled callback : callbacks) callback.action.run();
            assertEquals(0, tracked.reads);
            assertEquals(0, pending.reads);
            assertTrue(f.particles.isEmpty());
        }
    }

    @Test void worldTransferRemovalPreservesThePendingTeleportRegistration() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount mount = f.mount("dashboost");
            f.task.start();
            World destination = f.world("destination");
            f.dispatch(new EntityTeleportEvent(mount.horse, new Location(f.world, 10, 64, 20),
                    new Location(destination, 10, 64, 20)));
            f.dispatch(new EntityRemoveEvent(mount.horse, EntityRemoveEvent.Cause.UNLOAD));
            assertEquals(0, f.activeTimers());
            assertEquals(1, f.pendingCallbacks(), "the source-world removal must retain teleport reconciliation");
            mount.world = destination;
            f.runDeferred();
            assertEquals(1, f.activeTimers());
            f.task.run();
            assertEquals(1, f.particles.size());
            assertSame(destination, f.particles.getFirst().location().getWorld());
        }
    }

    @Test void cancelledDeathKeepsItsIndicatorButAnAcceptedDeathRemovesIt() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount mount = f.mount("dashboost");
            f.task.start();
            EntityDeathEvent death = new EntityDeathEvent(mount.horse,
                    proxy(org.bukkit.damage.DamageSource.class, (target, method, args) -> zero(method.getReturnType())),
                    new ArrayList<>());
            death.setCancelled(true);
            f.dispatch(death);
            assertEquals(1, f.activeTimers());
            f.task.run();
            assertEquals(1, f.particles.size());
            death.setCancelled(false);
            f.dispatch(death);
            assertEquals(0, f.activeTimers());
            mount.reads = 0;
            f.task.run();
            assertEquals(0, mount.reads);
            assertEquals(1, f.particles.size());
        }
    }

    @Test void trackedMetadataRemovalAndTraitDisablingStopFutureWork() throws Exception {
        try (Fixture f = new Fixture()) {
            Mount removed = f.mount("dashboost");
            Mount disabled = f.mount("dashboost");
            f.task.start();
            removed.values.remove(BetterHorseKeys.TRAIT);
            f.task.run();
            assertEquals(1, f.particles.size());
            assertEquals(1, f.activeTimers());
            removed.reads = 0;
            f.config.set("traits.dashboost.enabled", false);
            f.task.run();
            assertEquals(0, removed.reads);
            assertEquals(0, f.activeTimers());
            disabled.reads = 0;
            f.task.run();
            assertEquals(0, disabled.reads);
            assertEquals(1, f.particles.size());
        }
    }

    @Test void excludedWorldsAndDisabledMountTypesAreNeverRecurringEmitters() throws Exception {
        try (Fixture f = new Fixture()) {
            f.mount("dashboost");
            Mount donkey = f.mount(Donkey.class, "dashboost");
            Mount excluded = f.mount("dashboost");
            excluded.world = f.world("excluded");
            f.config.set("world-filter.worlds", List.of("excluded"));
            WorldAccessPolicy.reload(f.plugin);
            f.task.start();
            f.task.reconcile(excluded.horse);
            donkey.reads = excluded.reads = 0;
            f.worldScans = 0;
            f.task.run();
            assertEquals(1, f.particles.size());
            assertEquals(0, donkey.reads);
            assertEquals(0, excluded.reads);
            assertEquals(0, f.worldScans);
            f.config.set("settings.mount-types.donkeys", true);
            f.task.reload();
            f.task.run();
            assertEquals(3, f.particles.size());
            f.config.set("settings.mount-types.donkeys", false);
            f.task.run();
            assertEquals(4, f.particles.size());
            donkey.reads = 0;
            f.task.run();
            assertEquals(0, donkey.reads);
            assertEquals(5, f.particles.size());
        }
    }

    private record Indicator(String trait, Particle particle, int amount, double dx, double dy, double dz) { }
    private record Burst(Particle particle, Location location, int amount, double dx, double dy, double dz, double speed) { }
    private record Registration(Class<? extends Event> type, Listener listener, EventExecutor executor,
                                boolean ignoreCancelled) { }

    private static final class Fixture implements AutoCloseable {
        final Field instance = field(BetterHorses.class, "instance");
        final Field serverField = field(Bukkit.class, "server");
        final Object previousPlugin = instance.get(null), previousServer = serverField.get(null);
        final FileConfiguration config = new YamlConfiguration();
        final List<Mount> mounts = new ArrayList<>();
        final List<Scheduled> scheduled = new ArrayList<>();
        final List<Burst> particles = new ArrayList<>();
        final List<Registration> registrations = new ArrayList<>();
        final TestPlugin plugin;
        final World world;
        final Chunk chunk;
        final TraitParticleTask task;
        int worldScans;

        Fixture() throws Exception {
            Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
            plugin = (TestPlugin) unsafe.allocateInstance(TestPlugin.class);
            plugin.configuration = config;
            plugin.logger = Logger.getAnonymousLogger();
            plugin.logger.setUseParentHandlers(false);
            PluginDescriptionFile description = new PluginDescriptionFile("BetterHorses", "test", TestPlugin.class.getName());
            field(JavaPlugin.class, "description").set(plugin, description);
            field(JavaPlugin.class, "pluginMeta").set(plugin, description);
            field(JavaPlugin.class, "isEnabled").setBoolean(plugin, true);
            instance.set(null, plugin);
            world = world("world");
            chunk = proxy(Chunk.class, (target, method, args) -> method.getName().equals("getWorld")
                    ? world : zero(method.getReturnType()));
            BukkitScheduler scheduler = proxy(BukkitScheduler.class, (target, method, args) -> {
                if (method.getName().startsWith("runTask")) {
                    Scheduled callback = new Scheduled((Runnable) args[1], args.length > 3);
                    scheduled.add(callback);
                    return callback.handle;
                }
                return zero(method.getReturnType());
            });
            PluginManager plugins = proxy(PluginManager.class, (target, method, args) -> {
                if (method.getName().equals("registerEvents")) {
                    Listener listener = (Listener) args[0];
                    for (java.lang.reflect.Method handler : listener.getClass().getMethods()) {
                        EventHandler annotation = handler.getAnnotation(EventHandler.class);
                        if (annotation == null) continue;
                        @SuppressWarnings("unchecked") Class<? extends Event> type =
                                (Class<? extends Event>) handler.getParameterTypes()[0];
                        registrations.add(new Registration(type, listener, (registered, event) -> {
                            try { handler.invoke(registered, event); }
                            catch (ReflectiveOperationException failure) { throw new EventException(failure); }
                        }, annotation.ignoreCancelled()));
                    }
                } else if (method.getName().equals("registerEvent")) {
                    @SuppressWarnings("unchecked") Class<? extends Event> type = (Class<? extends Event>) args[0];
                    registrations.add(new Registration(type, (Listener) args[1], (EventExecutor) args[3],
                            args.length > 5 && (Boolean) args[5]));
                }
                return zero(method.getReturnType());
            });
            Server server = proxy(Server.class, (target, method, args) -> switch (method.getName()) {
                case "getScheduler" -> scheduler;
                case "getPluginManager" -> plugins;
                case "getWorlds" -> List.of(world);
                case "getBukkitVersion", "getMinecraftVersion" -> "1.20.6-R0.1-SNAPSHOT";
                case "isPrimaryThread" -> true;
                default -> zero(method.getReturnType());
            });
            serverField.set(null, server);
            field(JavaPlugin.class, "server").set(plugin, server);
            config.set("settings.trait-particle-indicator", true);
            config.set("traits.enabled", true);
            config.set("traits.dashboost.enabled", true);
            WorldAccessPolicy.reload(plugin);
            task = new TraitParticleTask(plugin);
            plugin.particleTask = task;
            field(BetterHorses.class, "traitParticleTask").set(plugin, task);
        }

        Mount mount(String trait) { return mount(Horse.class, trait); }
        Mount mount(Class<? extends AbstractHorse> type, String trait) {
            Mount mount = new Mount(this, type, trait);
            mounts.add(mount);
            return mount;
        }
        World world(String name) {
            return proxy(World.class, (target, method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getUID" -> UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
                case "getEntitiesByClass", "getEntities" -> {
                    worldScans++;
                    yield mounts.stream().filter(mount -> mount.valid && mount.world == target)
                            .map(mount -> mount.horse).toList();
                }
                case "spawnParticle" -> {
                    particles.add(new Burst((Particle) args[0], ((Location) args[1]).clone(), (Integer) args[2],
                            (Double) args[3], (Double) args[4], (Double) args[5], (Double) args[6]));
                    yield null;
                }
                case "equals" -> target == args[0];
                case "hashCode" -> System.identityHashCode(target);
                default -> zero(method.getReturnType());
            });
        }
        void dispatch(Event event) throws EventException {
            for (Registration registration : registrations) {
                if (registration.type().isInstance(event)
                        && !(registration.ignoreCancelled() && event instanceof Cancellable cancellable && cancellable.isCancelled())) {
                    registration.executor().execute(registration.listener(), event);
                }
            }
        }
        int activeTimers() { return (int) scheduled.stream().filter(callback -> callback.repeating && !callback.cancelled).count(); }
        int pendingCallbacks() { return (int) scheduled.stream().filter(callback -> !callback.repeating && !callback.cancelled).count(); }
        void runDeferred() {
            for (Scheduled callback : List.copyOf(scheduled)) if (!callback.cancelled && !callback.repeating) {
                callback.cancelled = true;
                callback.action.run();
            }
        }
        @Override public void close() throws Exception {
            try { task.shutdown(); }
            finally {
                config.set("world-filter.mode", "BLACKLIST");
                config.set("world-filter.worlds", List.of());
                WorldAccessPolicy.reload(plugin);
                instance.set(null, previousPlugin);
                serverField.set(null, previousServer);
            }
        }
    }

    private static final class Mount {
        final Map<NamespacedKey, Object> values = new HashMap<>();
        final UUID id = UUID.randomUUID();
        final AbstractHorse horse;
        World world;
        boolean valid = true;
        int reads;

        Mount(Fixture f, Class<? extends AbstractHorse> type, String trait) {
            world = f.world;
            if (trait != null) values.put(BetterHorseKeys.TRAIT, trait);
            PersistentDataContainer data = proxy(PersistentDataContainer.class, (target, method, args) -> switch (method.getName()) {
                case "get" -> values.get(args[0]);
                case "has" -> values.containsKey(args[0]);
                case "getOrDefault" -> values.getOrDefault(args[0], args[2]);
                case "getKeys" -> values.keySet();
                case "set" -> { values.put((NamespacedKey) args[0], args[2]); yield null; }
                case "remove" -> { values.remove(args[0]); yield null; }
                default -> zero(method.getReturnType());
            });
            horse = proxy(type, (target, method, args) -> {
                reads++;
                return switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getWorld" -> world;
                    case "getPersistentDataContainer" -> data;
                    case "getType" -> type == Donkey.class ? EntityType.DONKEY : EntityType.HORSE;
                    case "getLocation" -> new Location(world, 10, 64, 20);
                    case "isValid" -> valid;
                    case "isDead" -> !valid;
                    case "equals" -> target == args[0];
                    case "hashCode" -> System.identityHashCode(target);
                    default -> zero(method.getReturnType());
                };
            });
        }
    }

    public static class TestPlugin extends BetterHorses {
        FileConfiguration configuration;
        TraitParticleTask particleTask;
        Logger logger;
        @Override public FileConfiguration getConfig() { return configuration; }
        @Override public TraitParticleTask getTraitParticleTask() { return particleTask; }
        @Override public Logger getLogger() { return logger; }
        @Override public void debugLog(String action, String checkpoint, boolean success, String details) { }
    }

    private static final class Scheduled {
        final Runnable action;
        final boolean repeating;
        final BukkitTask handle;
        boolean cancelled;
        Scheduled(Runnable action, boolean repeating) {
            this.action = action;
            this.repeating = repeating;
            handle = proxy(BukkitTask.class, (target, method, args) -> {
                if (method.getName().equals("cancel")) cancelled = true;
                return zero(method.getReturnType());
            });
        }
    }

    private static Field field(Class<?> owner, String name) {
        try { Field field = owner.getDeclaredField(name); field.setAccessible(true); return field; }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
    private static Object zero(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == double.class) return 0.0D;
        if (type == float.class) return 0.0F;
        if (type == long.class) return 0L;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        return 0;
    }
}
