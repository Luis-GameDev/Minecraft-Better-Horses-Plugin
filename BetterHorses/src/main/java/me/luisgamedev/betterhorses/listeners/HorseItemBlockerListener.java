package me.luisgamedev.betterhorses.listeners;

import me.luisgamedev.betterhorses.BetterHorses;
import me.luisgamedev.betterhorses.api.BetterHorsesAPI;
import me.luisgamedev.betterhorses.commands.DespawnCommand;
import me.luisgamedev.betterhorses.utils.EmptyHorseItems;
import me.luisgamedev.betterhorses.utils.HorseItemTransaction;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Donkey;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Llama;
import org.bukkit.entity.Mule;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.SkeletonHorse;
import org.bukkit.entity.Strider;
import org.bukkit.entity.ZombieHorse;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.AbstractHorseInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

public class HorseItemBlockerListener implements Listener {

    private final NamespacedKey healthKey;

    public HorseItemBlockerListener() {
        this.healthKey = new NamespacedKey(BetterHorses.getInstance(), "health");
    }

    private boolean isHorseItem(ItemStack item) {
        if (item == null) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        PersistentDataContainer c = meta.getPersistentDataContainer();
        return c.has(healthKey, PersistentDataType.DOUBLE) || EmptyHorseItems.hasEmptyMarker(item);
    }

    private boolean isMountEntity(Object e) {
        return e instanceof Horse || e instanceof SkeletonHorse || e instanceof ZombieHorse
                || e instanceof Donkey || e instanceof Mule
                || e instanceof Llama || e instanceof Camel
                || e instanceof Pig || e instanceof Strider;
    }

    private boolean isMountTop(InventoryView view) {
        return view.getTopInventory() instanceof AbstractHorseInventory;
    }

    // Equipment dispense events share this handler list with ordinary dispensing.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (isHorseItem(event.getItem())) event.setCancelled(true);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent event) {
        if (isHorseItem(event.getItemInHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onConsume(PlayerItemConsumeEvent event) {
        if (isHorseItem(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player player)) return;
        ItemStack inHand = player.getInventory().getItemInMainHand();
        if (isHorseItem(inHand)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        InventoryView view = event.getView();
        if (!isMountTop(view)) return;
        int rawSlot = event.getRawSlot();
        int topSize = view.getTopInventory().getSize();
        boolean horseSlot = rawSlot >= 0 && rawSlot < topSize;
        // Block only transfers into the horse. Existing stored items must remain recoverable.
        boolean insertsHorseItem = switch (event.getAction()) {
            case PLACE_ALL, PLACE_SOME, PLACE_ONE, SWAP_WITH_CURSOR, UNKNOWN ->
                    horseSlot && isHorseItem(event.getCursor());
            case MOVE_TO_OTHER_INVENTORY ->
                    rawSlot >= topSize && isHorseItem(event.getCurrentItem());
            case HOTBAR_SWAP -> {
                ItemStack source = event.getClick() == ClickType.SWAP_OFFHAND
                        ? player.getInventory().getItemInOffHand()
                        : event.getHotbarButton() >= 0 && event.getHotbarButton() < 9
                            ? player.getInventory().getItem(event.getHotbarButton()) : null;
                yield horseSlot && isHorseItem(source);
            }
            default -> false;
        };
        if (insertsHorseItem) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!isHorseItem(event.getOldCursor())) return;

        InventoryView view = event.getView();
        Inventory top = view.getTopInventory();
        if (!(top instanceof AbstractHorseInventory)) return;

        int topSize = top.getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot >= 0 && rawSlot < topSize) {
                event.setCancelled(true);
                player.updateInventory();
                return;
            }
        }
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!isMountEntity(event.getRightClicked())) return;

        Player p = event.getPlayer();
        if (event.getHand() == EquipmentSlot.HAND && event.getRightClicked() instanceof AbstractHorse
                && EmptyHorseItems.isEnabled(BetterHorses.getInstance().getConfig())
                && BetterHorsesAPI.isEmptyHorseItem(p.getInventory().getItemInMainHand())) return;
        ItemStack main = p.getInventory().getItemInMainHand();
        ItemStack off = p.getInventory().getItemInOffHand();

        if (isHorseItem(main) || isHorseItem(off)) {
            event.setCancelled(true);
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCaptureEmpty(PlayerInteractEntityEvent event) {
        if (event.isCancelled()) return;
        BetterHorses plugin = BetterHorses.getInstance();
        if (event.getHand() != EquipmentSlot.HAND || !EmptyHorseItems.isEnabled(plugin.getConfig())
                || !(event.getRightClicked() instanceof AbstractHorse horse)) return;
        Player player = event.getPlayer();
        if (!HorseItemTransaction.ready(plugin, player) || !HorseItemTransaction.owned(horse)
                || !BetterHorsesAPI.isEmptyHorseItem(player.getInventory().getItemInMainHand())) return;
        event.setCancelled(true);
        if (!player.hasPermission("betterhorses.despawn")) {
            plugin.getLang().sendFormatted(player, "messages.insufficient-permission", "%command%", "/horse despawn");
            return;
        }
        DespawnCommand.captureHorseToItem(player, horse);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player) || !HorseItemTransaction.owned(player)) return;
        for (ItemStack item : event.getInventory().getMatrix()) if (isHorseItem(item)) {
            event.getInventory().setResult(null);
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!HorseItemTransaction.owned(player)) { event.setCancelled(true); return; }
        for (ItemStack item : event.getInventory().getMatrix()) if (isHorseItem(item)) {
            event.setCancelled(true);
            return;
        }
    }

}
