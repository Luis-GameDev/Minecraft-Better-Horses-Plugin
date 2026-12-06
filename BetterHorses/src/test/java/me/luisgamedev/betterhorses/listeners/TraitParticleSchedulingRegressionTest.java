package me.luisgamedev.betterhorses.listeners;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorse;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.tasks.TraitParticleTask;
import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Horse;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static me.luisgamedev.betterhorses.listeners.TraitLifecycleRegressionTest.*;
import static org.junit.jupiter.api.Assertions.*;

class TraitParticleSchedulingRegressionTest {
    @Test void discoveryDoesNotInstallRepeatingWorkForUntraitedOrDisabledHorses() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount untraited = f.mount(null);
            f.fixture.config.set("traits.hellmare.enabled", false);
            Mount disabled = f.mount("hellmare");
            Mount eligible = f.mount("dashboost");
            f.start();
            f.advance(10);
            assertEquals(1, f.repeatingTasks());
            untraited.reads = disabled.reads = 0;
            int scans = f.entityScans;
            f.advance(60);
            assertEquals(0, untraited.reads);
            assertEquals(0, disabled.reads);
            assertEquals(scans, f.entityScans, "particle ticks must not enumerate chunk entities again");
            assertTrue(eligible.reads > 0);
            assertTrue(f.bursts.size() >= 2);
        }
    }

    @Test void foliaParticleRecipesKeepTheirAmountsOffsetsAndDefaultCloudTraits() throws Exception {
        for (Recipe recipe : List.of(new Recipe("hellmare", Particle.FLAME),
                new Recipe("ghosthorse", Particle.SMOKE), new Recipe("dashboost", Particle.SWEEP_ATTACK),
                new Recipe("revenantcurse", Particle.SOUL), new Recipe("frosthooves", Particle.SNOWFLAKE),
                new Recipe("kickback", Particle.CRIT), new Recipe("fireheart", Particle.LAVA),
                new Recipe("heavenhooves", Particle.GLOW), new Recipe("skyburst", Particle.CLOUD),
                new Recipe("featherhooves", Particle.CLOUD), new Recipe("undead", Particle.CLOUD),
                new Recipe("custom-trait", Particle.CLOUD))) {
            try (ParticleFixture f = new ParticleFixture()) {
                f.fixture.config.set("traits." + recipe.trait + ".enabled", true);
                f.mount(recipe.trait);
                f.start();
                f.advance(30);
                assertFalse(f.bursts.isEmpty(), recipe.trait);
                Burst burst = f.bursts.getFirst();
                assertEquals(recipe.particle, burst.particle, recipe.trait);
                assertEquals(2, burst.amount);
                assertEquals(.3, burst.dx, 1e-12);
                assertEquals(.2, burst.dy, 1e-12);
                assertEquals(.3, burst.dz, 1e-12);
                assertEquals(.01, burst.speed, 1e-12);
                assertEquals(1.2, burst.location.getY(), 1e-12);
            }
        }
    }

    @Test void explicitTraitChangesAddAndRemoveOnlyThatHorsesParticleTask() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount(null);
            f.start();
            f.advance(10);
            assertEquals(0, f.repeatingTasks());
            f.onOwner(() -> new BetterHorse(mount.horse).setTrait("dashboost"));
            f.advance(25);
            assertEquals(1, f.repeatingTasks());
            assertFalse(f.bursts.isEmpty());
            f.onOwner(() -> new BetterHorse(mount.horse).setTrait(null));
            f.advance(2);
            assertEquals(0, f.repeatingTasks());
            mount.reads = 0;
            f.advance(60);
            assertEquals(0, mount.reads);
        }
    }

    @Test void removalAndReadditionDoNotLetAnOldCallbackCancelTheReplacement() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            f.start();
            f.advance(10);
            Runnable oldRetirement = mount.repeatingRetirements.getFirst();
            f.onOwner(() -> f.task.onRemoved(new EntityRemoveFromWorldEvent(mount.horse, f.world)));
            assertEquals(0, f.repeatingTasks());
            f.onOwner(() -> f.task.onAdded(new EntityAddToWorldEvent(mount.horse, f.world)));
            f.advance(3);
            assertEquals(1, f.repeatingTasks());
            oldRetirement.run();
            assertEquals(1, f.repeatingTasks());
            f.advance(25);
            assertFalse(f.bursts.isEmpty());
        }
    }

    @Test void retirementBeforeARepeatingHandleIsAttachedCancelsTheLateHandle() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            mount.retireRepeatingSynchronously = true;
            f.start();
            f.advance(10);
            assertEquals(0, f.repeatingTasks());
            assertTrue(mount.repeatingNativeTasks.stream().allMatch(task -> task.cancelled));
            assertTrue(f.bursts.isEmpty());
            mount.retireRepeatingSynchronously = false;
            f.onOwner(() -> f.task.onSpawn(new EntitySpawnEvent(mount.horse)));
            f.advance(25);
            assertEquals(1, f.repeatingTasks(), "a rejected first submission must not block later registration");
            assertFalse(f.bursts.isEmpty());
        }
    }

    @Test void shutdownDuringRepeatingSubmissionCancelsTheLateHandleAndFutureDiscovery() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            mount.shutdownDuringRepeatingSubmission = true;
            f.start();
            f.advance(10);
            assertEquals(0, f.repeatingTasks());
            assertTrue(mount.repeatingNativeTasks.stream().allMatch(task -> task.cancelled));
            int reads = mount.reads;
            f.advance(60);
            assertEquals(reads, mount.reads);
            assertTrue(f.bursts.isEmpty());
        }
    }

    @Test void aDisabledReloadCancelsEmittersAndStaleCallbacksCannotReadEntities() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            f.start();
            f.advance(10);
            List<Runnable> stale = f.fixture.tasks.stream().map(task -> task.action).toList();
            f.bursts.clear();
            f.fixture.config.set("settings.trait-particle-indicator", false);
            f.task.reload();
            assertEquals(0, f.repeatingTasks());
            mount.reads = 0;
            for (Runnable callback : stale) callback.run();
            assertEquals(0, mount.reads);
            assertTrue(f.bursts.isEmpty());
            f.fixture.config.set("settings.trait-particle-indicator", true);
            f.task.reload();
            f.advance(25);
            assertEquals(1, f.repeatingTasks());
            assertFalse(f.bursts.isEmpty());
        }
    }

    @Test void staleDiscoveryAndPendingRegistrationCannotRunAfterShutdown() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            f.start();
            List<Runnable> stale = f.fixture.tasks.stream().map(task -> task.action).toList();
            f.task.shutdown();
            mount.reads = 0;
            int scans = f.entityScans;
            for (Runnable callback : stale) callback.run();
            f.advance(50);
            assertEquals(0, mount.reads);
            assertEquals(scans, f.entityScans);
            assertEquals(0, f.repeatingTasks());
            assertTrue(f.bursts.isEmpty());
        }
    }

    @Test void reloadDuringEligibilityReadCannotOverwriteTheNewGeneration() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            mount.beforeDataRead = f.task::reload;
            f.start();
            f.advance(30);
            assertEquals(1, f.repeatingTasks());
            assertFalse(f.bursts.isEmpty(), "the stale initial callback must not remove the replacement");
        }
    }

    @Test void disablingDuringAnEmissionReadPreventsItsStaleBurst() throws Exception {
        try (ParticleFixture f = new ParticleFixture()) {
            Mount mount = f.mount("dashboost");
            f.start();
            f.advance(10);
            f.bursts.clear();
            mount.beforeDataRead = () -> {
                f.fixture.config.set("settings.trait-particle-indicator", false);
                f.task.reload();
            };
            f.advance(25);
            assertEquals(0, f.repeatingTasks());
            assertTrue(f.bursts.isEmpty(), "the old snapshot must not emit after a disabling reload");
        }
    }

    private record Recipe(String trait, Particle particle) { }
    private record Burst(Particle particle, Location location, int amount,
                         double dx, double dy, double dz, double speed) { }

    private static final class ParticleFixture implements AutoCloseable {
        final Fixture fixture = new Fixture();
        final List<Mount> mounts = new ArrayList<>();
        final List<Burst> bursts = new ArrayList<>();
        final Map<Task, ScheduledTask> handles = new IdentityHashMap<>();
        final World world;
        final TraitParticleTask task;
        boolean owner, region;
        int entityScans;

        ParticleFixture() throws Exception {
            Server original = Bukkit.getServer();
            Chunk[] loaded = new Chunk[1];
            world = proxy(World.class, (target, method, args) -> switch (method.getName()) {
                case "getLoadedChunks" -> loaded.clone();
                case "getName" -> "world";
                case "getUID" -> fixture.world.getUID();
                case "getEntities", "getEntitiesByClass" -> throw new AssertionError("Global entity enumeration");
                case "spawnParticle" -> {
                    assertTrue(owner, "particles must spawn on the entity's owner thread");
                    bursts.add(new Burst((Particle) args[0], ((Location) args[1]).clone(), (Integer) args[2],
                            (Double) args[3], (Double) args[4], (Double) args[5], (Double) args[6]));
                    yield null;
                }
                case "equals" -> target == args[0];
                case "hashCode" -> System.identityHashCode(target);
                default -> zero(method.getReturnType());
            });
            loaded[0] = proxy(Chunk.class, (target, method, args) -> switch (method.getName()) {
                case "getWorld" -> world;
                case "getEntities" -> {
                    assertTrue(region, "chunk entities must be read from their region");
                    entityScans++;
                    yield mounts.stream().filter(mount -> mount.valid).map(mount -> (Entity) mount.horse).toArray(Entity[]::new);
                }
                case "isLoaded", "isEntitiesLoaded" -> true;
                case "getX", "getZ" -> 0;
                default -> zero(method.getReturnType());
            });
            GlobalRegionScheduler global = proxy(GlobalRegionScheduler.class, (target, method, args) -> {
                if (method.getName().equals("run")) return handle(schedule((Consumer<ScheduledTask>) args[1], 1, 0, false));
                return zero(method.getReturnType());
            });
            RegionScheduler regions = proxy(RegionScheduler.class, (target, method, args) -> {
                if (method.getName().equals("runDelayed")) {
                    Consumer<ScheduledTask> action = (Consumer<ScheduledTask>) args[2];
                    Task nativeTask = schedule(current -> {
                        region = true;
                        try { action.accept(current); } finally { region = false; }
                    }, (Long) args[3], 0, false);
                    return handle(nativeTask);
                }
                return zero(method.getReturnType());
            });
            Server server = proxy(Server.class, (target, method, args) -> switch (method.getName()) {
                case "getWorlds" -> List.of(world);
                case "getGlobalRegionScheduler" -> global;
                case "getRegionScheduler" -> regions;
                case "isOwnedByCurrentRegion" -> owner;
                default -> method.invoke(original, args);
            });
            field(Bukkit.class, "server").set(null, server);
            field(JavaPlugin.class, "server").set(fixture.plugin, server);
            fixture.config.set("settings.trait-particle-indicator", true);
            WorldAccessPolicy.reload(fixture.plugin);
            task = new TraitParticleTask(fixture.plugin);
            field(BetterHorses.class, "traitParticleTask").set(fixture.plugin, task);
        }

        Task schedule(Consumer<ScheduledTask> action, long delay, long period, boolean owned) {
            Task nativeTask = fixture.addTask(null, delay, period);
            boolean[] running = {false}, cancelled = {false};
            ScheduledTask paper = proxy(ScheduledTask.class, (target, method, args) -> switch (method.getName()) {
                case "cancel" -> {
                    cancelled[0] = true;
                    nativeTask.cancelled = true;
                    yield zero(method.getReturnType());
                }
                case "getExecutionState" -> cancelled[0]
                        ? running[0] ? ScheduledTask.ExecutionState.CANCELLED_RUNNING : ScheduledTask.ExecutionState.CANCELLED
                        : running[0] ? ScheduledTask.ExecutionState.RUNNING
                        : nativeTask.cancelled ? ScheduledTask.ExecutionState.FINISHED : ScheduledTask.ExecutionState.IDLE;
                default -> zero(method.getReturnType());
            });
            handles.put(nativeTask, paper);
            nativeTask.action = () -> {
                boolean previous = owner;
                owner = owned;
                running[0] = true;
                try { action.accept(paper); }
                finally { running[0] = false; owner = previous; }
            };
            return nativeTask;
        }
        ScheduledTask handle(Task nativeTask) { return handles.get(nativeTask); }
        Mount mount(String trait) { Mount mount = new Mount(this, trait); mounts.add(mount); return mount; }
        void start() { task.start(); }
        void advance(int count) { fixture.advance(count); }
        void onOwner(Runnable action) { owner = true; try { action.run(); } finally { owner = false; } }
        long repeatingTasks() { return fixture.tasks.stream().filter(task -> task.period > 0 && !task.cancelled).count(); }
        @Override public void close() throws Exception {
            try { task.shutdown(); WorldAccessPolicy.reload(fixture.plugin); }
            finally { fixture.close(); }
        }
    }

    private static final class Mount {
        final ParticleFixture f;
        final Actor<Horse> actor;
        final Horse horse;
        final List<Runnable> repeatingRetirements = new ArrayList<>();
        final List<Task> repeatingNativeTasks = new ArrayList<>();
        boolean valid = true, retireRepeatingSynchronously, shutdownDuringRepeatingSubmission;
        Runnable beforeDataRead;
        int reads;

        Mount(ParticleFixture f, String trait) {
            this.f = f;
            actor = f.fixture.actor(Horse.class);
            if (trait != null) actor.values.put(BetterHorseKeys.TRAIT, trait);
            horse = proxy(Horse.class, (self, method, args) -> {
                String name = method.getName();
                if (!List.of("getScheduler", "getUniqueId", "equals", "hashCode").contains(name)) {
                    assertTrue(f.owner, "entity access outside owner thread: " + name);
                    reads++;
                }
                if (name.equals("getPersistentDataContainer") && beforeDataRead != null) {
                    Runnable callback = beforeDataRead;
                    beforeDataRead = null;
                    callback.run();
                }
                return switch (name) {
                    case "getWorld" -> f.world;
                    case "getLocation" -> new Location(f.world, 0, 0, 0);
                    case "isValid" -> valid;
                    case "isDead" -> !valid;
                    case "getScheduler" -> proxy(EntityScheduler.class, (target, scheduled, submitted) -> {
                        Consumer<ScheduledTask> action = (Consumer<ScheduledTask>) submitted[1];
                        Runnable retired = (Runnable) submitted[2];
                        long period = scheduled.getName().equals("runAtFixedRate") ? (Long) submitted[4] : 0L;
                        Task nativeTask = f.schedule(action, (Long) submitted[3], period, true);
                        if (period > 0) {
                            repeatingRetirements.add(retired);
                            repeatingNativeTasks.add(nativeTask);
                            if (retireRepeatingSynchronously) retired.run();
                            if (shutdownDuringRepeatingSubmission) f.task.shutdown();
                        }
                        return f.handle(nativeTask);
                    });
                    default -> actor.invoke(self, method, args);
                };
            });
        }
    }
}
