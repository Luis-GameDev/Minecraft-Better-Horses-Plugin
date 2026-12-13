package me.luisgamedev.betterhorses.tasks;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.scheduler.ScheduledTaskHandle;
import me.luisgamedev.betterhorses.traits.TraitParticleResolver;
import me.luisgamedev.betterhorses.utils.RuntimeCompat;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.EnumSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Entity-owned ambient particles, scheduled only after a mount proves eligible. */
public final class TraitParticleTask implements Listener {
    private final BetterHorses plugin;
    private final Object lifecycleLock = new Object();
    private final AtomicLong generation = new AtomicLong();
    private final ConcurrentMap<UUID, ManagedTask> emitters = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, ManagedTask> pending = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, ManagedTask> discovery = new ConcurrentHashMap<>();
    private volatile Snapshot settings = Snapshot.disabled();
    private volatile boolean stopped = true;

    public TraitParticleTask(BetterHorses plugin) { this.plugin = plugin; }

    public void start() {
        if (!stopped) return;
        stopped = false;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        reload();
    }

    public synchronized void reload() {
        Snapshot next = snapshot(plugin.getConfig());
        long epoch;
        List<ManagedTask> retired;
        synchronized (lifecycleLock) {
            if (stopped) return;
            epoch = generation.incrementAndGet();
            retired = detach();
            settings = next;
        }
        retired.forEach(ManagedTask::cancel);
        if (!next.enabled()) return;
        ManagedTask scan = install(UUID.randomUUID(), discovery, epoch);
        if (!scan.current()) { scan.cancel(); return; }
        try {
            scan.attach(plugin.scheduler().global(ignored -> {
                try {
                    if (!scan.current()) return;
                    for (World world : Bukkit.getWorlds()) {
                        if (!scan.current()) return;
                        if (!WorldAccessPolicy.isEnabled(world)) continue;
                        for (Chunk chunk : world.getLoadedChunks()) discover(chunk, epoch);
                    }
                } finally { scan.cancel(); }
            }));
        } catch (RuntimeException | LinkageError failure) {
            scan.cancel();
            throw failure;
        }
    }

    private void discover(Chunk chunk, long epoch) {
        ManagedTask scan = install(UUID.randomUUID(), discovery, epoch);
        if (!scan.current()) { scan.cancel(); return; }
        Location location = new Location(chunk.getWorld(), chunk.getX() << 4, 0, chunk.getZ() << 4);
        try {
            scan.attach(plugin.scheduler().region(location, 1L, ignored -> {
                try {
                    if (!scan.current() || !chunk.isLoaded() || !chunk.isEntitiesLoaded()) return;
                    for (Entity entity : chunk.getEntities()) request(entity, epoch);
                } finally { scan.cancel(); }
            }));
        } catch (RuntimeException | LinkageError failure) {
            scan.cancel();
            throw failure;
        }
    }

    /** May be called by lifecycle/API notifications; all entity inspection is deferred to its owner. */
    public void reconcile(AbstractHorse horse) { request(horse, generation.get()); }

    private void request(Entity entity, long epoch) {
        if (!(entity instanceof AbstractHorse horse)) return;
        UUID id = horse.getUniqueId();
        ManagedTask candidate;
        ManagedTask previous;
        synchronized (lifecycleLock) {
            if (stopped || epoch != generation.get() || !settings.enabled()) return;
            previous = pending.get(id);
            if (previous != null && previous.current()) return;
            candidate = new ManagedTask(id, pending, epoch);
            pending.put(id, candidate);
        }
        if (previous != null) previous.cancel();
        if (!candidate.current()) { candidate.cancel(); return; }
        try {
            candidate.attach(plugin.scheduler().entity(horse, 1L, ignored -> {
                try { reconcileOwned(horse, candidate); }
                finally { candidate.cancel(); }
            }, candidate::cancel));
        } catch (RuntimeException | LinkageError failure) {
            candidate.cancel();
            throw failure;
        }
    }

    private void reconcileOwned(AbstractHorse horse, ManagedTask notification) {
        if (!notification.current()) return;
        Snapshot snapshot = settings;
        Particle particle = particle(horse, snapshot);
        ManagedTask previous;
        ManagedTask emitter;
        synchronized (lifecycleLock) {
            // Generation validation and replacement form one operation. An old region
            // callback must never remove or overwrite a replacement from a reload.
            if (!notification.current()) return;
            previous = emitters.remove(notification.id);
            emitter = particle == null ? null : new ManagedTask(notification.id, emitters, notification.epoch);
            if (emitter != null) emitters.put(notification.id, emitter);
        }
        if (previous != null) previous.cancel();
        if (emitter == null) return;
        if (!emitter.current()) { emitter.cancel(); return; }
        try {
            emitter.attach(plugin.scheduler().entityRepeating(horse, 1L, 20L, ignored -> {
                if (!emitter.current()) { emitter.cancel(); return; }
                Particle current = particle(horse, snapshot);
                if (current == null || !emitter.current()) { emitter.cancel(); return; }
                // Preserve Folia's existing two-particle ambient burst and offsets.
                horse.getWorld().spawnParticle(current, horse.getLocation().add(0, 1.2, 0), 2, .3, .2, .3, .01);
            }, emitter::cancel));
        } catch (RuntimeException | LinkageError failure) {
            emitter.cancel();
            throw failure;
        }
    }

    private Particle particle(AbstractHorse horse, Snapshot snapshot) {
        if (!horse.isValid() || horse.isDead() || !WorldAccessPolicy.isEnabled(horse.getWorld())) return null;
        SupportedMountType type = SupportedMountType.fromEntity(horse).orElse(null);
        if (type == null || !snapshot.mounts().contains(type)) return null;
        String trait = horse.getPersistentDataContainer().get(BetterHorseKeys.TRAIT, PersistentDataType.STRING);
        return trait == null ? null : snapshot.particles().get(trait.toLowerCase(Locale.ROOT));
    }

    public void forget(AbstractHorse horse) {
        UUID id = horse.getUniqueId();
        ManagedTask emitter;
        ManagedTask notification;
        synchronized (lifecycleLock) {
            emitter = emitters.remove(id);
            notification = pending.remove(id);
        }
        if (emitter != null) emitter.cancel();
        if (notification != null) notification.cancel();
    }

    public void shutdown() {
        List<ManagedTask> retired;
        synchronized (lifecycleLock) {
            stopped = true;
            generation.incrementAndGet();
            retired = detach();
            settings = Snapshot.disabled();
        }
        retired.forEach(ManagedTask::cancel);
        HandlerList.unregisterAll(this);
    }

    /** Called under lifecycleLock; cancel detached handles afterward, outside the lock. */
    private List<ManagedTask> detach() {
        List<ManagedTask> retired = new ArrayList<>(pending.values());
        retired.addAll(emitters.values());
        retired.addAll(discovery.values());
        pending.clear();
        emitters.clear();
        discovery.clear();
        return retired;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) { request(event.getEntity(), generation.get()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdded(EntityAddToWorldEvent event) { request(event.getEntity(), generation.get()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRemoved(EntityRemoveFromWorldEvent event) {
        if (event.getEntity() instanceof AbstractHorse horse) forget(horse);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoaded(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) request(entity, generation.get());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesUnloaded(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) if (entity instanceof AbstractHorse horse) forget(horse);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(EntityTeleportEvent event) { request(event.getEntity(), generation.get()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof AbstractHorse horse) forget(horse);
    }

    private Snapshot snapshot(FileConfiguration config) {
        if (!config.getBoolean("settings.trait-particle-indicator", false)
                || !config.getBoolean("traits.enabled", true)) return Snapshot.disabled();
        Set<SupportedMountType> mounts = EnumSet.noneOf(SupportedMountType.class);
        for (SupportedMountType type : SupportedMountType.values()) if (type.isEnabled(config)) mounts.add(type);
        Map<String, Particle> particles = new HashMap<>();
        ConfigurationSection traits = config.getConfigurationSection("traits");
        if (traits != null) for (String trait : traits.getKeys(false)) {
            if (!traits.isConfigurationSection(trait) || !traits.getBoolean(trait + ".enabled", false)) continue;
            String key = trait.toLowerCase(Locale.ROOT);
            Particle fallback = switch (key) {
                case "hellmare" -> Particle.FLAME;
                case "ghosthorse" -> RuntimeCompat.particle("SMOKE", "SMOKE_NORMAL");
                case "dashboost" -> Particle.SWEEP_ATTACK;
                case "revenantcurse" -> Particle.SOUL;
                case "frosthooves" -> Particle.SNOWFLAKE;
                case "kickback" -> Particle.CRIT;
                case "fireheart" -> Particle.LAVA;
                case "heavenhooves" -> Particle.GLOW;
                default -> Particle.CLOUD;
            };
            particles.put(key, TraitParticleResolver.getTraitParticle(config, key, fallback));
        }
        return new Snapshot(Set.copyOf(mounts), Map.copyOf(particles));
    }

    private ManagedTask install(UUID id, ConcurrentMap<UUID, ManagedTask> owner, long epoch) {
        ManagedTask task = new ManagedTask(id, owner, epoch);
        ManagedTask previous = null;
        synchronized (lifecycleLock) {
            if (!stopped && epoch == generation.get()) previous = owner.put(id, task);
        }
        if (previous != null) previous.cancel();
        return task;
    }

    private record Snapshot(Set<SupportedMountType> mounts, Map<String, Particle> particles) {
        static Snapshot disabled() { return new Snapshot(Set.of(), Map.of()); }
        boolean enabled() { return !mounts.isEmpty() && !particles.isEmpty(); }
    }

    private final class ManagedTask implements ScheduledTaskHandle {
        private final UUID id;
        private final ConcurrentMap<UUID, ManagedTask> owner;
        private final long epoch;
        private final AtomicBoolean done = new AtomicBoolean();
        private final AtomicReference<ScheduledTaskHandle> handle = new AtomicReference<>();

        private ManagedTask(UUID id, ConcurrentMap<UUID, ManagedTask> owner, long epoch) {
            this.id = id;
            this.owner = owner;
            this.epoch = epoch;
        }

        private boolean current() {
            ScheduledTaskHandle submitted = handle.get();
            return !done.get() && !stopped && epoch == generation.get() && owner.get(id) == this
                    && (submitted == null || !submitted.isDone());
        }

        private void attach(ScheduledTaskHandle submitted) {
            handle.set(submitted);
            if (!current() || submitted.isDone()) cancel();
        }

        @Override public void cancel() {
            done.set(true);
            owner.remove(id, this);
            ScheduledTaskHandle submitted = handle.getAndSet(null);
            if (submitted != null) submitted.cancel();
        }

        @Override public boolean isCancelled() {
            ScheduledTaskHandle submitted = handle.get();
            return done.get() || (submitted != null && submitted.isCancelled());
        }

        @Override public boolean isDone() {
            ScheduledTaskHandle submitted = handle.get();
            return done.get() || (submitted != null && submitted.isDone());
        }
    }
}
