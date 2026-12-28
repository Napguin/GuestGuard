package dev.community.guestguard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.entity.Wolf;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/** One test for every gap found in the security review of 1.2.0. */
class SecurityTest {

    private ServerMock server;
    private GuestGuard plugin;
    private WorldMock world;
    private PlayerMock admin, guest, trial, member;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        plugin = MockBukkit.load(GuestGuard.class);
        admin = server.addPlayer("Admin");
        admin.setOp(true);
        guest = server.addPlayer("Guest");
        trial = server.addPlayer("Trial");
        member = server.addPlayer("Member");
        plugin.approve(trial);
        plugin.makeMember(member);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private <T extends Event> T call(T e) {
        server.getPluginManager().callEvent(e);
        return e;
    }

    private void click(Player p, int slot) {
        call(new InventoryClickEvent(p.getOpenInventory(), InventoryType.SlotType.CONTAINER, slot,
                ClickType.LEFT, InventoryAction.PICKUP_ALL));
        server.getScheduler().performOneTick();
    }

    private boolean menuOpen(Player p) {
        var top = p.getOpenInventory().getTopInventory();
        return top != null && top.getHolder() instanceof Menu;
    }

    private File file(String name) {
        return new File(plugin.getDataFolder(), name);
    }

    private long backups(String name) {
        return java.util.Arrays.stream(plugin.getDataFolder().list()).filter(f -> f.startsWith(name + ".broken-")).count();
    }

    private Block block(Material m) {
        Block b = world.getBlockAt(5, 5, 5);
        b.setType(m);
        return b;
    }

    private PlayerInteractEvent use(Player p, Action a, Material item, Block b) {
        return call(new PlayerInteractEvent(p, a, item == null ? null : new ItemStack(item), b,
                b == null ? BlockFace.SELF : BlockFace.UP, EquipmentSlot.HAND));
    }

    // ---------------------------------------------------------------- Broken files

    @Test
    void reloadWithBrokenPlayersFileKeepsApprovals() throws Exception {
        Files.writeString(file("players.yml").toPath(), "players: [unclosed\n");
        assertEquals("players.yml", plugin.reload());
        assertEquals(Rank.MEMBER, plugin.rank(member));
    }

    @Test
    void startWithBrokenFilesKeepsBackups() throws Exception {
        Files.writeString(file("players.yml").toPath(), "players: [unclosed\n");
        Files.writeString(file("config.yml").toPath(), "trial:\n  required-playtime-hours: 99\n  oops: [unclosed\n");
        plugin.onEnable();
        assertEquals(1, backups("players.yml"));
        assertEquals(1, backups("config.yml"));
        assertEquals(Rank.GUEST, plugin.rank(trial), "unknown players must never get more rights");
    }

    @Test
    void menuChangeKeepsManualEdits() throws Exception {
        var path = file("config.yml").toPath();
        Files.writeString(path, Files.readString(path).replace("required-playtime-hours: 5", "required-playtime-hours: 42"));
        plugin.changeSetting("guest.no-hunger", false);
        assertEquals(42, plugin.trialHours());
        assertTrue(Files.readString(path).contains("42"));
    }

    @Test
    void menuChangeWithBrokenConfigKeepsBackup() throws Exception {
        Files.writeString(file("config.yml").toPath(), "oops: [unclosed\n");
        plugin.changeSetting("guest.no-hunger", false);
        assertEquals(1, backups("config.yml"));
    }

    // ---------------------------------------------------------------- Trial bypasses

    @Test
    void onlyTrialDispensersAreBlocked() {
        Block b = block(Material.DISPENSER);
        for (Material m : new Material[]{Material.TNT, Material.LAVA_BUCKET, Material.FLINT_AND_STEEL}) {
            plugin.setOwner(b, trial.getUniqueId());
            assertTrue(call(new BlockDispenseEvent(b, new ItemStack(m), new Vector())).isCancelled(), m.name());
            plugin.setOwner(b, member.getUniqueId());
            assertFalse(call(new BlockDispenseEvent(b, new ItemStack(m), new Vector())).isCancelled(), m.name());
        }
        plugin.setOwner(b, trial.getUniqueId());
        assertFalse(call(new BlockDispenseEvent(b, new ItemStack(Material.ARROW), new Vector())).isCancelled());
    }

    @Test
    void trialCannotBlowUpBeds() {
        Block bed = block(Material.RED_BED);
        assertNotEquals(Event.Result.DENY, use(trial, Action.RIGHT_CLICK_BLOCK, null, bed).useInteractedBlock());
        world.setEnvironment(World.Environment.NETHER);
        assertEquals(Event.Result.DENY, use(trial, Action.RIGHT_CLICK_BLOCK, null, bed).useInteractedBlock());
        assertNotEquals(Event.Result.DENY, use(member, Action.RIGHT_CLICK_BLOCK, null, bed).useInteractedBlock());
    }

    @Test
    void trialCannotDestroyChestMinecart() {
        Vehicle chest = (Vehicle) world.spawnEntity(trial.getLocation(), EntityType.CHEST_MINECART);
        assertTrue(call(new VehicleDestroyEvent(chest, trial)).isCancelled());
        assertFalse(call(new VehicleDestroyEvent(chest, member)).isCancelled());
        Vehicle plain = (Vehicle) world.spawnEntity(trial.getLocation(), EntityType.MINECART);
        assertFalse(call(new VehicleDestroyEvent(plain, trial)).isCancelled());
    }

    @Test
    void petsCountAsTheirOwner() {
        Wolf wolf = (Wolf) world.spawnEntity(trial.getLocation(), EntityType.WOLF);
        assertSame(wolf, GuestGuard.sourceOf(wolf));
        wolf.setTamed(true);
        wolf.setOwner(trial);
        assertSame(trial, GuestGuard.sourceOf(wolf));
    }

    // ---------------------------------------------------------------- Guest bypasses

    @Test
    void openContainerClosesOnRevoke() {
        Inventory chest = Bukkit.createInventory(null, 27, Component.text("chest"));
        member.openInventory(chest);
        plugin.revoke(member);
        assertNotSame(chest, member.getOpenInventory().getTopInventory());
    }

    @Test
    void guestCannotUseItemsTowardsWater() {
        for (Material m : new Material[]{Material.OAK_BOAT, Material.PIG_SPAWN_EGG}) {
            assertEquals(Event.Result.DENY, use(guest, Action.RIGHT_CLICK_AIR, m, null).useItemInHand());
            assertNotEquals(Event.Result.DENY, use(member, Action.RIGHT_CLICK_AIR, m, null).useItemInHand());
        }
    }

    @Test
    void guestCannotHitDragonEggButStillOpensDoors() {
        assertEquals(Event.Result.DENY,
                use(guest, Action.LEFT_CLICK_BLOCK, null, block(Material.DRAGON_EGG)).useInteractedBlock());
        assertNotEquals(Event.Result.DENY,
                use(guest, Action.RIGHT_CLICK_BLOCK, null, block(Material.OAK_DOOR)).useInteractedBlock());
    }

    @Test
    void privateMessagesShareTheChatCooldown() {
        assertFalse(call(new PlayerCommandPreprocessEvent(guest, "/msg Admin hi")).isCancelled());
        assertTrue(call(new PlayerCommandPreprocessEvent(guest, "/minecraft:tell Admin hi")).isCancelled());
        assertFalse(call(new PlayerCommandPreprocessEvent(guest, "/spawn")).isCancelled());
        for (int i = 0; i < 3; i++) {
            assertFalse(call(new PlayerCommandPreprocessEvent(member, "/msg Admin hi")).isCancelled());
        }
    }

    // ---------------------------------------------------------------- Menu and messages

    @Test
    void moderatorManagesPlayersButNotSettings() {
        member.addAttachment(plugin, GuestGuard.PERM_ADMIN, true);
        member.performCommand("guest approve Guest");
        assertEquals(Rank.TRIAL, plugin.rank(guest));

        member.performCommand("guest gui");
        assertTrue(menuOpen(member));
        assertNull(member.getOpenInventory().getTopInventory().getItem(16));
        click(member, 16);
        click(member, 21);
        assertTrue(plugin.getConfig().getBoolean("world.prevent-creeper-block-damage"));
    }

    @Test
    void settingsStopWorkingWhenRightsAreRemoved() {
        var rights = member.addAttachment(plugin, GuestGuard.PERM_ADMIN, true);
        rights.setPermission(GuestGuard.PERM_SETTINGS, true);
        Menu.openSettings(plugin, member);
        rights.setPermission(GuestGuard.PERM_SETTINGS, false);
        click(member, 0);
        assertTrue(plugin.getConfig().getBoolean("guest.no-damage"));
    }

    @Test
    void menuClosesWhenPluginIsDisabled() {
        admin.performCommand("guest gui");
        assertTrue(menuOpen(admin));
        server.getPluginManager().disablePlugin(plugin);
        assertFalse(menuOpen(admin));
    }

    @Test
    void approveButtonContainsNameAndNoInjectedTags() {
        var gson = GsonComponentSerializer.gson();
        assertTrue(gson.serialize(plugin.msg("admin-guest-join", "Guest_1")).contains("/guest approve Guest_1"));
        assertFalse(gson.serialize(plugin.msg("admin-guest-join", "x'><red>y")).contains("\"red\""));
    }

    // ---------------------------------------------------------------- Found with bots on a real server (1.3.0)

    @Test
    void guestsCannotTriggerSculkByStepping() {
        for (Material m : new Material[]{Material.SCULK_SHRIEKER, Material.SCULK_SENSOR}) {
            assertEquals(Event.Result.DENY, use(guest, Action.PHYSICAL, null, block(m)).useInteractedBlock());
            assertNotEquals(Event.Result.DENY, use(member, Action.PHYSICAL, null, block(m)).useInteractedBlock());
        }
    }

    @Test
    void trialPlayersCannotLightExistingTnt() {
        Block tnt = block(Material.TNT);
        assertTrue(call(new TNTPrimeEvent(tnt, TNTPrimeEvent.PrimeCause.PLAYER, trial, null)).isCancelled());
        assertFalse(call(new TNTPrimeEvent(tnt, TNTPrimeEvent.PrimeCause.PLAYER, member, null)).isCancelled());
        assertFalse(call(new TNTPrimeEvent(tnt, TNTPrimeEvent.PrimeCause.REDSTONE, null, null)).isCancelled());
    }

    @Test
    void projectileAndHungerSwitchesDecideWhichItemsGuestsCanUse() {
        assertEquals(Event.Result.DENY, use(guest, Action.RIGHT_CLICK_AIR, Material.SNOWBALL, null).useItemInHand());
        assertEquals(Event.Result.DENY, use(guest, Action.RIGHT_CLICK_AIR, Material.BREAD, null).useItemInHand());
        plugin.getConfig().set("guest.projectiles", true);
        plugin.getConfig().set("guest.no-hunger", false);
        for (Material m : new Material[]{Material.SNOWBALL, Material.BREAD}) {
            assertNotEquals(Event.Result.DENY, use(guest, Action.RIGHT_CLICK_AIR, m, null).useItemInHand());
        }
        for (Material m : new Material[]{Material.OAK_BOAT, Material.PIG_SPAWN_EGG, Material.CARROT}) {
            assertEquals(Event.Result.DENY, use(guest, Action.RIGHT_CLICK_AIR, m, null).useItemInHand());
        }
    }
}
