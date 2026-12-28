package dev.community.guestguard;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.data.Directional;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Vehicle;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.block.DoubleChest;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/** Restrictions for players with rank TRIAL, plus container owner tagging for everyone. */
public final class TrialListener implements Listener {

    private static final List<BlockFace> SIDES = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);

    private final GuestGuard plugin;

    public TrialListener(GuestGuard plugin) {
        this.plugin = plugin;
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private boolean trial(Entity e) {
        return e instanceof Player p && plugin.isTrial(p);
    }

    private boolean protectContainers() {
        return cfg().getBoolean("trial.protect-foreign-containers");
    }

    private boolean banned(ItemStack item) {
        return item != null && plugin.bannedTrialItems().contains(item.getType());
    }

    private boolean foreignContainer(Block b, UUID player) {
        return b.getState(false) instanceof Container && !plugin.isOwnedBy(b, player);
    }

    // ---------------------------------------------------------------- Owner tagging (all non-guests)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void tagOwner(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (plugin.isGuest(p)) return;
        Block b = e.getBlockPlaced();
        Material type = b.getType();
        UUID owner = p.getUniqueId();
        // Next tick, so the block entity definitely exists in the world
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (b.getType() == type && b.getState(false) instanceof Container) plugin.setOwner(b, owner);
        });
    }

    // ---------------------------------------------------------------- Placing / breaking

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (!trial(p)) return;

        if (banned(e.getItemInHand()) || plugin.bannedTrialItems().contains(e.getBlockPlaced().getType())) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-banned-item", p.getName()));
            return;
        }
        if (!protectContainers()) return;

        Block b = e.getBlockPlaced();
        Material m = b.getType();
        // A chest next to someone else's chest would merge into a double chest -> access to their items
        if (mergingChest(m)) {
            for (BlockFace f : SIDES) {
                Block n = b.getRelative(f);
                if (mergingChest(n.getType()) && !plugin.isOwnedBy(n, p.getUniqueId())) {
                    e.setCancelled(true);
                    p.sendActionBar(plugin.msg("trial-foreign-container", p.getName()));
                    return;
                }
            }
        }
        // A hopper under someone else's container would drain it
        boolean drains = m == Material.HOPPER && foreignContainer(b.getRelative(BlockFace.UP), p.getUniqueId());
        // Pointing into someone else's dispenser would load it with banned items
        boolean fills = (m == Material.HOPPER || m == Material.DROPPER) && b.getBlockData() instanceof Directional d
                && foreignContainer(b.getRelative(d.getFacing()), p.getUniqueId());
        if (drains || fills) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-foreign-container", p.getName()));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (trial(p) && protectContainers() && foreignContainer(e.getBlock(), p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-foreign-container", p.getName()));
        }
    }

    private static boolean mergingChest(Material m) {
        return m.name().endsWith("CHEST") && m != Material.ENDER_CHEST; // includes newer types such as copper chests
    }

    /** Minecarts and boats with a chest drop their contents when destroyed. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent e) {
        if (foreignVehicle(e.getVehicle(), e.getAttacker())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent e) {
        if (foreignVehicle(e.getVehicle(), e.getAttacker())) e.setCancelled(true);
    }

    private boolean foreignVehicle(Vehicle v, Entity attacker) {
        if (attacker == null || !(v instanceof InventoryHolder) || !protectContainers()) return false;
        if (!(GuestGuard.sourceOf(attacker) instanceof Player p) || !plugin.isTrial(p)) return false;
        p.sendActionBar(plugin.msg("trial-foreign-container", p.getName()));
        return true;
    }

    // ---------------------------------------------------------------- Using items

    /** Dispensers of trial players don't fire banned items such as TNT or lava. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        if (banned(e.getItem()) && plugin.isOwnedByTrial(e.getBlock())) e.setCancelled(true);
    }

    /** Lighting TNT that is already there: flint and steel, fire charges, burning arrows. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPrimeTnt(TNTPrimeEvent e) {
        if (e.getPrimingEntity() == null || !plugin.bannedTrialItems().contains(Material.TNT)) return;
        if (GuestGuard.sourceOf(e.getPrimingEntity()) instanceof Player p && plugin.isTrial(p)) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-banned-item", p.getName()));
        }
    }

    /** Beds outside the overworld and respawn anchors outside the nether explode when used. */
    @EventHandler(priority = EventPriority.LOW)
    public void onExplosiveBlock(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || !trial(e.getPlayer())) return;
        World.Environment env = b.getWorld().getEnvironment();
        boolean bed = Tag.BEDS.isTagged(b.getType()) && (env == World.Environment.NETHER || env == World.Environment.THE_END);
        boolean anchor = b.getType() == Material.RESPAWN_ANCHOR && env != World.Environment.NETHER;
        if (bed || anchor) {
            e.setUseInteractedBlock(Event.Result.DENY);
            e.getPlayer().sendActionBar(plugin.msg("trial-banned-item", e.getPlayer().getName()));
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!trial(p) || !banned(e.getItem())) return;
        e.setUseItemInHand(Event.Result.DENY);
        if (e.getAction().isRightClick()) p.sendActionBar(plugin.msg("trial-banned-item", p.getName()));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (trial(e.getPlayer()) && plugin.bannedTrialItems().contains(e.getBucket())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(plugin.msg("trial-banned-item", e.getPlayer().getName()));
        }
    }

    /** E.g. flint and steel on a creeper. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (trial(p) && banned(p.getInventory().getItem(e.getHand()))) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-banned-item", p.getName()));
        }
    }

    // ---------------------------------------------------------------- Containers

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p) || !plugin.isTrial(p) || !protectContainers()) return;
        if (e.getInventory().getType() == InventoryType.MERCHANT) return; // trading is fine

        InventoryHolder holder = e.getInventory().getHolder(false);
        boolean foreign = false;
        if (holder instanceof DoubleChest dc) {
            foreign = !ownsChest(dc.getLeftSide(), p) || !ownsChest(dc.getRightSide(), p);
        } else if (holder instanceof Container c) {
            foreign = !plugin.isOwnedBy(c.getBlock(), p.getUniqueId());
        } else if (holder instanceof Entity ent && ent != p) {
            // Chest minecarts, chest boats, other people's donkeys ...
            foreign = !(ent instanceof Tameable t && p.getUniqueId().equals(t.getOwnerUniqueId()));
        }
        if (foreign) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-foreign-container", p.getName()));
        }
    }

    private boolean ownsChest(InventoryHolder side, Player p) {
        return side instanceof Chest c && plugin.isOwnedBy(c.getBlock(), p.getUniqueId());
    }

    // ---------------------------------------------------------------- Combat

    /** Potion effects such as poison are not damage by the thrower, so they need their own check. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent e) {
        if (!(e.getPotion().getShooter() instanceof Player p) || !plugin.isTrial(p) || cfg().getBoolean("trial.allow-pvp")) return;
        for (LivingEntity victim : e.getAffectedEntities()) {
            if (victim instanceof Player && victim != p) e.setIntensity(victim, 0);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent e) {
        if (!(e.getEntity().getSource() instanceof Player p) || !plugin.isTrial(p) || cfg().getBoolean("trial.allow-pvp")) return;
        e.getAffectedEntities().removeIf(victim -> victim instanceof Player && victim != p);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (!(GuestGuard.sourceOf(e.getDamager()) instanceof Player p) || !plugin.isTrial(p)) return;
        Entity victim = e.getEntity();
        if (victim == p) return;

        boolean block = false;
        if (victim instanceof Player && !cfg().getBoolean("trial.allow-pvp")) block = true;
        if (cfg().getBoolean("trial.protect-pets-and-villagers")) {
            if (victim instanceof Villager || victim instanceof WanderingTrader) block = true;
            if (victim instanceof Tameable t && t.isTamed() && !p.getUniqueId().equals(t.getOwnerUniqueId())) block = true;
        }
        if (block) {
            e.setCancelled(true);
            p.sendActionBar(plugin.msg("trial-no-pvp", p.getName()));
        }
    }
}
