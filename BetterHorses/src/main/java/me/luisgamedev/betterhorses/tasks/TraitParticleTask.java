package me.luisgamedev.betterhorses.tasks;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorseKeys;
import me.luisgamedev.betterhorses.traits.TraitParticleResolver;
import me.luisgamedev.betterhorses.utils.SupportedMountType;
import me.luisgamedev.betterhorses.utils.WorldAccessPolicy;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Entity;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Emits ambient indicators only for loaded mounts registered with an eligible trait. */
public final class TraitParticleTask implements Runnable, Listener {
    private final BetterHorses plugin;
    private final Map<UUID, TrackedHorse> horses = new HashMap<>();
    private final Map<String, Indicator> indicators = new HashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private BukkitTask timer;
    private boolean started;

    public TraitParticleTask() {
        this(BetterHorses.getInstance());
    }

    public TraitParticleTask(BetterHorses plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (started) return;
        started = true;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        registerRemovalEvent();
        reload();
    }

    /** Discover loaded mounts once; ordinary particle ticks never enumerate world entities. */
    public void reload() {
        clear();
        if (!started || !enabled(plugin.getConfig())) return;
        for (World world : Bukkit.getWorlds()) {
            if (!WorldAccessPolicy.isEnabled(world)) continue;
            for (AbstractHorse horse : world.getEntitiesByClass(AbstractHorse.class)) reconcile(horse);
        }
    }

    public void shutdown() {
        started = false;
        clear();
        HandlerList.unregisterAll(this);
    }

    private void clear() {
        if (timer != null) timer.cancel();
        timer = null;
        pending.values().forEach(Pending::cancel);
        pending.clear();
        horses.clear();
        indicators.clear();
    }

    /** Call on the owning thread after changing a live mount's trait metadata. */
    public void reconcile(AbstractHorse horse) {
        FileConfiguration config = plugin.getConfig();
        if (!started || !enabled(config) || !horse.isValid() || horse.isDead()
                || !WorldAccessPolicy.isEnabled(horse.getWorld())) {
            forget(horse);
            return;
        }
        SupportedMountType type = SupportedMountType.fromEntity(horse).orElse(null);
        Indicator indicator = type == null || !type.isEnabled(config) ? null : indicator(horse, config);
        if (indicator == null) horses.remove(horse.getUniqueId());
        else horses.put(horse.getUniqueId(), new TrackedHorse(horse, type));
        updateTimer();
    }

    public void forget(AbstractHorse horse) {
        UUID id = horse.getUniqueId();
        horses.remove(id);
        Pending request = pending.remove(id);
        if (request != null) request.cancel();
        updateTimer();
    }

    @Override
    public void run() {
        if (!started) return;
        FileConfiguration config = plugin.getConfig();
        if (!enabled(config)) {
            clear();
            return;
        }
        Iterator<TrackedHorse> iterator = horses.values().iterator();
        while (iterator.hasNext()) {
            TrackedHorse tracked = iterator.next();
            AbstractHorse horse = tracked.horse();
            if (!horse.isValid() || horse.isDead() || !WorldAccessPolicy.isEnabled(horse.getWorld())
                    || !tracked.type().isEnabled(config)) {
                iterator.remove();
                continue;
            }
            // Revalidate only existing emitters. Removed/disabled traits stop immediately,
            // including edits by integrations that directly changed an emitter's metadata.
            Indicator indicator = indicator(horse, config);
            if (indicator == null) iterator.remove();
            else indicator.spawn(horse);
        }
        updateTimer();
    }

    private Indicator indicator(AbstractHorse horse, FileConfiguration config) {
        String trait = horse.getPersistentDataContainer().get(BetterHorseKeys.TRAIT, PersistentDataType.STRING);
        if (trait == null) return null;
        String key = trait.toLowerCase(Locale.ROOT);
        if (!config.getBoolean("traits." + key + ".enabled", false)) return null;
        // Resolve configurable particles once per trait, and again after configuration reload.
        return indicators.computeIfAbsent(key, this::createIndicator);
    }

    private Indicator createIndicator(String trait) {
        return switch (trait) {
            case "skyburst" -> indicator(trait, Particle.CLOUD, 1, 0.3, 0.1, 0.3);
            case "hellmare" -> indicator(trait, Particle.FLAME, 4, 0.3, 0.1, 0.3);
            case "ghosthorse" -> new Indicator(TraitParticleResolver.getTraitParticle(trait, "SMOKE", "SMOKE_NORMAL"),
                    4, 0.25, 0.2, 0.25);
            case "dashboost" -> indicator(trait, Particle.SWEEP_ATTACK, 2, 0.2, 0.1, 0.2);
            case "revenantcurse" -> indicator(trait, Particle.SOUL, 3, 0.25, 0.3, 0.25);
            case "frosthooves" -> indicator(trait, Particle.SNOWFLAKE, 3, 0.3, 0.1, 0.3);
            case "kickback" -> indicator(trait, Particle.CRIT, 2, 0.25, 0.2, 0.25);
            case "featherhooves" -> indicator(trait, Particle.CLOUD, 2, 0.2, 0.3, 0.2);
            case "fireheart" -> indicator(trait, Particle.LAVA, 2, 0.2, 0.1, 0.2);
            case "heavenhooves" -> indicator(trait, Particle.GLOW, 2, 0.2, 0.3, 0.2);
            default -> null;
        };
    }

    private Indicator indicator(String trait, Particle fallback, int count, double dx, double dy, double dz) {
        return new Indicator(TraitParticleResolver.getTraitParticle(trait, fallback), count, dx, dy, dz);
    }

    private boolean enabled(FileConfiguration config) {
        return config.getBoolean("settings.trait-particle-indicator", false)
                && config.getBoolean("traits.enabled", true);
    }

    private void updateTimer() {
        if (started && !horses.isEmpty()) {
            if (timer == null) timer = Bukkit.getScheduler().runTaskTimer(plugin, this, 20L, 20L);
        } else if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    private void request(Entity entity) {
        if (!started || !(entity instanceof AbstractHorse horse) || !enabled(plugin.getConfig())) return;
        UUID id = horse.getUniqueId();
        if (pending.containsKey(id)) return;
        Pending request = new Pending(horse);
        pending.put(id, request);
        // Breeding, item restoration, trait callbacks and undead conversion finish first.
        request.task = Bukkit.getScheduler().runTask(plugin, () -> {
            if (pending.remove(id, request) && started) reconcile(horse);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) { request(event.getEntity()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoaded(EntitiesLoadEvent event) { event.getEntities().forEach(this::request); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesUnloaded(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) if (entity instanceof AbstractHorse horse) forget(horse);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        for (TrackedHorse tracked : new ArrayList<>(horses.values())) {
            if (tracked.horse().getWorld().equals(event.getWorld())) forget(tracked.horse());
        }
        for (Pending request : new ArrayList<>(pending.values())) {
            if (request.horse.getWorld().equals(event.getWorld())) forget(request.horse);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(EntityTeleportEvent event) { request(event.getEntity()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) { request(event.getEntity()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof AbstractHorse horse) forget(horse);
    }

    @SuppressWarnings("unchecked")
    private void registerRemovalEvent() {
        // Do not require Bukkit's newer removal event or a Paper-only event to load this class.
        for (String name : new String[]{"org.bukkit.event.entity.EntityRemoveEvent",
                "com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent"}) {
            try {
                Class<? extends Event> type = (Class<? extends Event>) Class.forName(name, false, plugin.getClass().getClassLoader());
                plugin.getServer().getPluginManager().registerEvent(type, this, EventPriority.MONITOR,
                        (ignored, event) -> {
                            if (event instanceof EntityEvent removal && removal.getEntity() instanceof AbstractHorse horse) {
                                horses.remove(horse.getUniqueId());
                                updateTimer();
                                // Transfers remove the mount from its old world before the
                                // deferred teleport callback can register it in the new one.
                                // Keep that callback; a deleted mount instead fails validity.
                            }
                        }, plugin, true);
                return;
            } catch (ClassNotFoundException ignored) {
                // Unload/death hooks and the tracked-mount validity check remain available.
            }
        }
    }

    private record TrackedHorse(AbstractHorse horse, SupportedMountType type) { }

    private record Indicator(Particle particle, int count, double dx, double dy, double dz) {
        void spawn(AbstractHorse horse) {
            horse.getWorld().spawnParticle(particle, horse.getLocation().add(0, 1.2, 0), count, dx, dy, dz, 0.01);
        }
    }

    private static final class Pending {
        private final AbstractHorse horse;
        private BukkitTask task;

        private Pending(AbstractHorse horse) { this.horse = horse; }
        private void cancel() { if (task != null) task.cancel(); }
    }
}
