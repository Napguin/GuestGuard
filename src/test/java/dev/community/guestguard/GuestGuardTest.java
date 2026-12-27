package dev.community.guestguard;

import org.bukkit.ExplosionResult;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.CreeperMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GuestGuardTest {

    private ServerMock server;
    private GuestGuard plugin;
    private WorldMock world;
    private PlayerMock admin;
    private PlayerMock guest;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        plugin = MockBukkit.load(GuestGuard.class);
        admin = server.addPlayer("Admin");
        admin.setOp(true);
        guest = server.addPlayer("Guest");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Creeper creeper() {
        return (Creeper) world.spawnEntity(guest.getLocation(), EntityType.CREEPER);
    }

    /** The simulated server can't ignite creepers, so target and igniter are given directly. */
    private Creeper creeper(Player target, Player igniter) {
        CreeperMock c = new CreeperMock(server, UUID.randomUUID()) {
            private LivingEntity current = target;

            @Override
            public LivingEntity getTarget() {
                return current;
            }

            @Override
            public void setTarget(LivingEntity t) {
                current = t;
            }

            @Override
            public Entity getIgniter() {
                return igniter;
            }
        };
        c.setLocation(guest.getLocation());
        return c;
    }

    private boolean primeCancelled(Creeper c) {
        ExplosionPrimeEvent e = new ExplosionPrimeEvent(c, 3, false);
        server.getPluginManager().callEvent(e);
        return e.isCancelled();
    }

    private EntityExplodeEvent explode(Creeper c) {
        List<Block> blocks = new ArrayList<>(List.of(world.getBlockAt(0, 1, 0), world.getBlockAt(1, 1, 0)));
        EntityExplodeEvent e = new EntityExplodeEvent(c, c.getLocation(), blocks, 1f, ExplosionResult.DESTROY);
        server.getPluginManager().callEvent(e);
        return e;
    }

    private void click(Player p, int slot) {
        InventoryClickEvent e = new InventoryClickEvent(p.getOpenInventory(), InventoryType.SlotType.CONTAINER, slot,
                ClickType.LEFT, InventoryAction.PICKUP_ALL);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled(), "menu items must not be takeable");
        server.getScheduler().performOneTick();
    }

    private boolean menuOpen(Player p) {
        var top = p.getOpenInventory().getTopInventory();
        return top != null && top.getHolder() instanceof Menu;
    }

    private Material icon(Player p, int slot) {
        var item = p.getOpenInventory().getTopInventory().getItem(slot);
        return item == null ? Material.AIR : item.getType();
    }

    // ---------------------------------------------------------------- Creepers

    @Test
    void creeperCannotTargetGuestButCanTargetMember() {
        var onGuest = new EntityTargetLivingEntityEvent(creeper(), guest, EntityTargetEvent.TargetReason.CLOSEST_PLAYER);
        server.getPluginManager().callEvent(onGuest);
        assertTrue(onGuest.isCancelled());

        var onAdmin = new EntityTargetLivingEntityEvent(creeper(), admin, EntityTargetEvent.TargetReason.CLOSEST_PLAYER);
        server.getPluginManager().callEvent(onAdmin);
        assertFalse(onAdmin.isCancelled());
    }

    @Test
    void creeperIgnitedByGuestDoesNotExplode() {
        assertTrue(primeCancelled(creeper(null, guest)));
    }

    @Test
    void creeperHuntingGuestDoesNotExplodeAndLosesTarget() {
        Creeper c = creeper(guest, null);
        assertTrue(primeCancelled(c));
        assertNull(c.getTarget());
    }

    @Test
    void creeperTriggeredByMemberExplodesWithoutBlockDamage() {
        Creeper c = creeper(admin, null);
        assertFalse(primeCancelled(c));
        EntityExplodeEvent e = explode(c);
        assertFalse(e.isCancelled());
        assertTrue(e.blockList().isEmpty());
    }

    @Test
    void creeperBlockDamageCanBeAllowed() {
        plugin.changeSetting("world.prevent-creeper-block-damage", false);
        assertEquals(2, explode(creeper()).blockList().size());
    }

    // ---------------------------------------------------------------- Menu

    @Test
    void adminManagesGuestThroughMenu() {
        admin.performCommand("guest gui");
        click(admin, 10);                       // guests online
        assertEquals(Material.PLAYER_HEAD, icon(admin, 0));
        click(admin, 0);                        // the guest
        click(admin, 11);                       // approve
        assertEquals(Rank.TRIAL, plugin.rank(guest));
        click(admin, 13);                       // make member
        assertEquals(Rank.MEMBER, plugin.rank(guest));
        click(admin, 15);                       // revoke
        assertEquals(Rank.GUEST, plugin.rank(guest));
    }

    @Test
    void settingsMenuTogglesAndSaves() {
        admin.performCommand("guest gui");
        click(admin, 16);                       // settings
        assertTrue(plugin.getConfig().getBoolean("guest.no-damage"));
        click(admin, 0);
        assertFalse(plugin.getConfig().getBoolean("guest.no-damage"));
        plugin.reload();
        assertFalse(plugin.getConfig().getBoolean("guest.no-damage"));

        assertEquals(Boolean.TRUE, world.getGameRuleValue(GameRule.REDUCED_DEBUG_INFO));
        click(admin, 22);                       // hide coordinates
        assertEquals(Boolean.FALSE, world.getGameRuleValue(GameRule.REDUCED_DEBUG_INFO));

        click(admin, 23);                       // trial playtime +1h
        assertEquals(6, plugin.trialHours());
    }

    @Test
    void guestCannotOpenMenu() {
        guest.performCommand("guest gui");
        assertFalse(menuOpen(guest));
    }

    @Test
    void menuStopsWorkingWhenAdminRightsAreRemoved() {
        Menu.openPlayers(plugin, admin, Rank.GUEST, 0);
        admin.setOp(false);
        click(admin, 0);
        assertFalse(menuOpen(admin));
    }
}
