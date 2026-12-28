package dev.community.guestguard;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.ItemStack;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Restrictions for players with rank GUEST. */
public final class GuestListener implements Listener {

    /** Commands that send text to others and therefore share the chat cooldown. */
    private static final Set<String> MESSAGE_COMMANDS = Set.of(
            "msg", "tell", "w", "whisper", "m", "t", "pm", "dm", "r", "reply", "me", "teammsg", "tm", "mail", "helpop");

    private static final Set<Material> PROJECTILE_ITEMS = EnumSet.of(
            Material.BOW, Material.CROSSBOW, Material.TRIDENT, Material.SNOWBALL, Material.EGG, Material.ENDER_PEARL,
            Material.SPLASH_POTION, Material.LINGERING_POTION, Material.EXPERIENCE_BOTTLE, Material.WIND_CHARGE);

    /** Food that would be planted when used on a block. */
    private static final Set<Material> PLANTABLE_FOOD = EnumSet.of(
            Material.CARROT, Material.POTATO, Material.SWEET_BERRIES, Material.GLOW_BERRIES);

    private final GuestGuard plugin;
    private final Map<UUID, Long> lastChat = new ConcurrentHashMap<>();

    public GuestListener(GuestGuard plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- Helpers

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private boolean guest(Entity e) {
        return e instanceof Player p && plugin.isGuest(p);
    }

    private void deny(Player p) {
        p.sendActionBar(plugin.msg("not-allowed", p.getName()));
    }

    private boolean blockAllowed(Block b) {
        Material m = b.getType();
        String a = "guest.allowed.";
        if (Tag.DOORS.isTagged(m)) return cfg().getBoolean(a + "doors");
        if (Tag.TRAPDOORS.isTagged(m)) return cfg().getBoolean(a + "trapdoors");
        if (Tag.FENCE_GATES.isTagged(m)) return cfg().getBoolean(a + "fence-gates");
        if (Tag.BUTTONS.isTagged(m)) return cfg().getBoolean(a + "buttons");
        if (m == Material.LEVER) return cfg().getBoolean(a + "levers");
        if (Tag.BEDS.isTagged(m)) return cfg().getBoolean(a + "beds");
        if (m == Material.CRAFTING_TABLE) return cfg().getBoolean(a + "crafting-table");
        if (m == Material.ENDER_CHEST || b.getState(false) instanceof Container) {
            return cfg().getBoolean("guest.open-containers");
        }
        return false;
    }

    /** Items a guest may use: projectiles if they are switched on, food if guests get hungry. */
    private boolean itemAllowed(ItemStack item) {
        if (item == null) return false;
        Material m = item.getType();
        if (PROJECTILE_ITEMS.contains(m)) return cfg().getBoolean("guest.projectiles");
        return m.isEdible() && !m.isBlock() && !PLANTABLE_FOOD.contains(m) && !cfg().getBoolean("guest.no-hunger");
    }

    // ---------------------------------------------------------------- Join / quit

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.refresh(p);
        if (!plugin.isGuest(p)) return;
        p.sendMessage(plugin.msg("guest-join", p.getName()));
        plugin.getServer().getOnlinePlayers().stream()
                .filter(o -> o.hasPermission(GuestGuard.PERM_ADMIN))
                .forEach(o -> o.sendMessage(plugin.msg("admin-guest-join", p.getName())));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastChat.remove(e.getPlayer().getUniqueId());
    }

    // ---------------------------------------------------------------- Building

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (guest(e.getPlayer())) { e.setCancelled(true); deny(e.getPlayer()); }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (guest(e.getPlayer())) { e.setCancelled(true); deny(e.getPlayer()); }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (guest(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (guest(e.getPlayer())) { e.setCancelled(true); deny(e.getPlayer()); }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (guest(e.getPlayer())) { e.setCancelled(true); deny(e.getPlayer()); }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSign(SignChangeEvent e) {
        if (guest(e.getPlayer())) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- Block interaction

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!guest(p)) return;
        Block b = e.getClickedBlock();

        if (e.getAction() == Action.PHYSICAL) {
            if (b == null) return;
            Material m = b.getType();
            boolean trample = m == Material.FARMLAND || m == Material.TURTLE_EGG || m == Material.SNIFFER_EGG;
            boolean plate = Tag.PRESSURE_PLATES.isTagged(m) && !cfg().getBoolean("guest.allowed.pressure-plates");
            boolean sculk = m == Material.SCULK_SHRIEKER || m == Material.SCULK_SENSOR || m == Material.CALIBRATED_SCULK_SENSOR;
            if (trample || plate || sculk) e.setCancelled(true);
            return;
        }

        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            // Hitting is enough for some blocks, e.g. it teleports a dragon egg away
            e.setCancelled(true);
            deny(p);
            return;
        }
        if (e.getAction() == Action.RIGHT_CLICK_AIR) {
            // Clicking on water counts as air: boats, spawn eggs ...
            if (!itemAllowed(e.getItem())) e.setUseItemInHand(Event.Result.DENY);
            return;
        }

        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b != null) {
            // Never use the held item on blocks (buckets, flint and steel, bone meal, spawn eggs ...)
            if (!itemAllowed(e.getItem())) e.setUseItemInHand(Event.Result.DENY);
            if (!blockAllowed(b)) {
                e.setUseInteractedBlock(Event.Result.DENY);
                if (b.getType().isInteractable()) deny(p);
            }
        }
    }

    /** Frost walker boots turn water into ice. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBlockForm(EntityBlockFormEvent e) {
        if (guest(e.getEntity())) e.setCancelled(true);
    }

    /** Sculk sensors and shriekers don't hear guests, so they can't summon a warden. Stepping on them: see onInteract. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSculk(BlockReceiveGameEvent e) {
        if (guest(e.getEntity())) e.setCancelled(true);
    }

    /** Safety net: block container inventories even if they are opened some other way. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent e) {
        if (!guest(e.getPlayer()) || e.getInventory().getHolder() instanceof Menu) return;
        switch (e.getInventory().getType()) {
            case CRAFTING, PLAYER, CREATIVE -> { }
            case WORKBENCH -> { if (!cfg().getBoolean("guest.allowed.crafting-table")) e.setCancelled(true); }
            default -> { if (!cfg().getBoolean("guest.open-containers")) e.setCancelled(true); }
        }
    }

    // ---------------------------------------------------------------- Entities

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent e) {
        if (guest(e.getPlayer()) && !cfg().getBoolean("guest.interact-with-entities")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEntityInteractAt(PlayerInteractAtEntityEvent e) {
        if (guest(e.getPlayer()) && !cfg().getBoolean("guest.interact-with-entities")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (guest(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        if (e.getRemover() != null && guest(GuestGuard.sourceOf(e.getRemover()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent e) {
        if (e.getAttacker() != null && guest(GuestGuard.sourceOf(e.getAttacker()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent e) {
        if (e.getAttacker() != null && guest(GuestGuard.sourceOf(e.getAttacker()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent e) {
        if (guest(e.getEntered()) && !cfg().getBoolean("guest.interact-with-entities")) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- Damage / hunger / combat

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (guest(e.getEntity()) && cfg().getBoolean("guest.no-hunger")) {
            e.setCancelled(true);
            e.getEntity().setFoodLevel(20);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !plugin.isGuest(p)) return;
        if (!cfg().getBoolean("guest.no-damage")) return;
        e.setCancelled(true);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            // Otherwise the guest would fall through the void forever
            p.teleportAsync(p.getWorld().getSpawnLocation());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (guest(GuestGuard.sourceOf(e.getDamager())) && !cfg().getBoolean("guest.attack-entities")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onProjectile(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && plugin.isGuest(p)
                && !cfg().getBoolean("guest.projectiles")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (guest(e.getTarget()) && cfg().getBoolean("guest.mobs-ignore-guests")) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- Items

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (guest(e.getPlayer()) && !cfg().getBoolean("guest.drop-items")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (guest(e.getEntity()) && !cfg().getBoolean("guest.pick-up-items")) e.setCancelled(true);
    }

    /** Arrows and tridents have their own pick-up event. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onArrowPickup(PlayerPickupArrowEvent e) {
        if (guest(e.getPlayer()) && !cfg().getBoolean("guest.pick-up-items")) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- Chat / commands

    /** True if the guest has to wait. Otherwise the waiting time starts again. */
    private boolean onCooldown(Player p) {
        long cooldownMs = cfg().getLong("guest.chat-cooldown-seconds") * 1000L;
        if (cooldownMs <= 0) return false;
        long now = System.currentTimeMillis();
        Long last = lastChat.get(p.getUniqueId());
        if (last != null && now - last < cooldownMs) {
            p.sendMessage(plugin.msg("chat-cooldown", p.getName()));
            return true;
        }
        lastChat.put(p.getUniqueId(), now);
        return false;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!guest(e.getPlayer())) return;
        var allowed = cfg().getStringList("guest.allowed-commands");
        String command = e.getMessage().substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        int colon = command.indexOf(':');
        if (colon >= 0) command = command.substring(colon + 1); // minecraft:msg -> msg
        if (!allowed.isEmpty() && !allowed.contains(command)) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(plugin.msg("command-blocked", e.getPlayer().getName()));
        } else if (MESSAGE_COMMANDS.contains(command) && onCooldown(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (plugin.isGuest(p) && onCooldown(p)) e.setCancelled(true);
    }
}
