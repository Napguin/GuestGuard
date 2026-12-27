package dev.community.guestguard;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

/** Forwards clicks to the open menu and makes sure no items can be taken out or put in. */
public final class MenuListener implements Listener {

    private final GuestGuard plugin;

    public MenuListener(GuestGuard plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) return;

        int slot = e.getSlot();
        var type = e.getClick();
        // Inventories must not be opened or closed inside the click event, so run it one tick later
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || p.getOpenInventory().getTopInventory().getHolder() != menu) return;
            if (!p.hasPermission(GuestGuard.PERM_ADMIN)) { // rights may have been removed meanwhile
                p.closeInventory();
                return;
            }
            menu.click(slot, type);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }
}
