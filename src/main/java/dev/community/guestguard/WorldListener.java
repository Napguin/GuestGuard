package dev.community.guestguard;

import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;

/** Creeper protection, independent of who stands next to the creeper. */
public final class WorldListener implements Listener {

    private final GuestGuard plugin;

    public WorldListener(GuestGuard plugin) {
        this.plugin = plugin;
    }

    private boolean protectWorld() {
        return plugin.getConfig().getBoolean("world.prevent-creeper-block-damage");
    }

    private boolean guest(Entity e) {
        return e instanceof Player p && plugin.isGuest(p);
    }

    /** A creeper that hunts a guest or was ignited by one never explodes. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPrime(ExplosionPrimeEvent e) {
        if (!(e.getEntity() instanceof Creeper c)) return;
        boolean hunting = guest(c.getTarget()) && plugin.getConfig().getBoolean("guest.mobs-ignore-guests");
        if (hunting || guest(c.getIgniter())) {
            e.setCancelled(true);
            if (hunting) c.setTarget(null);
        }
    }

    /** All other creepers still hurt players, but leave the blocks alone. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (e.getEntity() instanceof Creeper && protectWorld()) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        if (e.getRemover() instanceof Creeper && protectWorld()) e.setCancelled(true);
    }

    /** Armor stands and the contents of item frames. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDecorationDamage(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Creeper && protectWorld()
                && (e.getEntity() instanceof ArmorStand || e.getEntity() instanceof Hanging)) {
            e.setCancelled(true);
        }
    }
}
