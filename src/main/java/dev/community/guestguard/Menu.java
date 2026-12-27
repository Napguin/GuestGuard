package dev.community.guestguard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** One open admin menu. The menu is its own inventory holder, so clicks can be recognised safely. */
public final class Menu implements InventoryHolder {

    private static final int PER_PAGE = 45;

    private record Toggle(String path, String label, Material icon) { }

    private static final List<Toggle> TOGGLES = List.of(
            new Toggle("guest.no-damage", "Guests take no damage", Material.SHIELD),
            new Toggle("guest.no-hunger", "Guests get no hunger", Material.COOKED_BEEF),
            new Toggle("guest.mobs-ignore-guests", "Mobs ignore guests", Material.ZOMBIE_HEAD),
            new Toggle("guest.open-containers", "Guests can open containers", Material.CHEST),
            new Toggle("guest.drop-items", "Guests can drop items", Material.DROPPER),
            new Toggle("guest.pick-up-items", "Guests can pick up items", Material.HOPPER),
            new Toggle("guest.attack-entities", "Guests can attack players and animals", Material.IRON_SWORD),
            new Toggle("guest.projectiles", "Guests can use projectiles", Material.BOW),
            new Toggle("guest.interact-with-entities", "Guests can use entities (trade, ride ...)", Material.LEAD),
            new Toggle("guest.allowed.doors", "Guests can use doors", Material.OAK_DOOR),
            new Toggle("guest.allowed.trapdoors", "Guests can use trapdoors", Material.OAK_TRAPDOOR),
            new Toggle("guest.allowed.fence-gates", "Guests can use fence gates", Material.OAK_FENCE_GATE),
            new Toggle("guest.allowed.buttons", "Guests can use buttons", Material.STONE_BUTTON),
            new Toggle("guest.allowed.levers", "Guests can use levers", Material.LEVER),
            new Toggle("guest.allowed.pressure-plates", "Guests can use pressure plates", Material.STONE_PRESSURE_PLATE),
            new Toggle("guest.allowed.beds", "Guests can use beds", Material.RED_BED),
            new Toggle("guest.allowed.crafting-table", "Guests can use crafting tables", Material.CRAFTING_TABLE),
            new Toggle("trial.enabled", "Trial period", Material.CLOCK),
            new Toggle("trial.protect-foreign-containers", "Trial: only own containers", Material.TRAPPED_CHEST),
            new Toggle("trial.allow-pvp", "Trial: PvP allowed", Material.DIAMOND_SWORD),
            new Toggle("trial.protect-pets-and-villagers", "Trial: protect pets and villagers", Material.BONE),
            new Toggle("world.prevent-creeper-block-damage", "Creepers don't destroy blocks", Material.CREEPER_HEAD),
            new Toggle(GuestGuard.HIDE_COORDINATES, "Hide coordinates (everyone)", Material.COMPASS));

    private final GuestGuard plugin;
    private final Inventory inventory;
    private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();

    private Menu(GuestGuard plugin, int rows, String title) {
        this.plugin = plugin;
        this.inventory = Bukkit.createInventory(this, rows * 9, Component.text(title));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    void click(int slot, ClickType type) {
        Consumer<ClickType> action = actions.get(slot);
        if (action != null) action.accept(type);
    }

    // ---------------------------------------------------------------- Pages

    public static void openMain(GuestGuard plugin, Player admin) {
        Menu m = new Menu(plugin, 3, "GuestGuard");
        m.button(10, Material.PLAYER_HEAD, "Guests online: " + m.playersOf(Rank.GUEST).size(), NamedTextColor.GOLD,
                t -> openPlayers(plugin, admin, Rank.GUEST, 0), "Approve new players");
        m.button(12, Material.CLOCK, "Trial players: " + m.playersOf(Rank.TRIAL).size(), NamedTextColor.AQUA,
                t -> openPlayers(plugin, admin, Rank.TRIAL, 0), "Players in their trial period");
        m.button(14, Material.EMERALD, "Members: " + m.playersOf(Rank.MEMBER).size(), NamedTextColor.GREEN,
                t -> openPlayers(plugin, admin, Rank.MEMBER, 0), "Players with full rights");
        if (admin.hasPermission(GuestGuard.PERM_SETTINGS)) {
            m.button(16, Material.COMPARATOR, "Settings", NamedTextColor.YELLOW,
                    t -> openSettings(plugin, admin), "Switch restrictions on and off");
        }
        admin.openInventory(m.inventory);
    }

    public static void openPlayers(GuestGuard plugin, Player admin, Rank rank, int page) {
        Menu m = new Menu(plugin, 6, "GuestGuard - " + switch (rank) {
            case GUEST -> "Guests online";
            case TRIAL -> "Trial players";
            case MEMBER -> "Members";
        });
        List<Map.Entry<UUID, String>> all = m.playersOf(rank).entrySet().stream()
                .sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER)).toList();
        int lastPage = Math.max(0, (all.size() - 1) / PER_PAGE);
        int current = Math.min(page, lastPage);

        int slot = 0;
        for (var e : all.stream().skip((long) current * PER_PAGE).limit(PER_PAGE).toList()) {
            m.head(slot, e.getKey(), e.getValue(), "Click to manage");
            m.actions.put(slot++, t -> openPlayer(plugin, admin, e.getKey(), e.getValue(), rank));
        }
        if (all.isEmpty()) m.button(22, Material.BARRIER, "Nobody here", NamedTextColor.GRAY, null);
        if (current > 0) m.button(45, Material.ARROW, "Previous page", NamedTextColor.WHITE,
                t -> openPlayers(plugin, admin, rank, current - 1));
        m.button(49, Material.OAK_DOOR, "Back", NamedTextColor.WHITE, t -> openMain(plugin, admin));
        if (current < lastPage) m.button(53, Material.ARROW, "Next page", NamedTextColor.WHITE,
                t -> openPlayers(plugin, admin, rank, current + 1));
        admin.openInventory(m.inventory);
    }

    private static void openPlayer(GuestGuard plugin, Player admin, UUID uuid, String name, Rank from) {
        Menu m = new Menu(plugin, 3, "GuestGuard - " + name);
        OfflinePlayer target = Bukkit.getOfflinePlayer(uuid);
        Rank rank = plugin.rank(uuid);

        if (rank == Rank.TRIAL) {
            m.head(4, uuid, name, "Rank: " + rank,
                    "Trial playtime left: " + GuestGuard.formatTicks(plugin.remainingTrialTicks(target)));
        } else {
            m.head(4, uuid, name, "Rank: " + rank);
        }
        if (rank != Rank.TRIAL && plugin.trialEnabled()) {
            m.button(11, Material.CLOCK, rank == Rank.GUEST ? "Approve (start trial)" : "Put on trial",
                    NamedTextColor.AQUA, t -> {
                        plugin.approve(target);
                        plugin.getLogger().info(admin.getName() + " put " + name + " on trial");
                        openPlayer(plugin, admin, uuid, name, from);
                    }, "Limited rights until enough playtime");
        }
        if (rank != Rank.MEMBER) {
            m.button(13, Material.EMERALD, "Make member", NamedTextColor.GREEN, t -> {
                plugin.makeMember(target);
                plugin.getLogger().info(admin.getName() + " made " + name + " a member");
                openPlayer(plugin, admin, uuid, name, from);
            }, "Full rights right away");
        }
        if (rank != Rank.GUEST) {
            m.button(15, Material.BARRIER, "Revoke", NamedTextColor.RED, t -> {
                plugin.revoke(target);
                plugin.getLogger().info(admin.getName() + " revoked " + name);
                openPlayer(plugin, admin, uuid, name, from);
            }, "Back to guest");
        }
        m.button(22, Material.OAK_DOOR, "Back", NamedTextColor.WHITE, t -> openPlayers(plugin, admin, from, 0));
        admin.openInventory(m.inventory);
    }

    public static void openSettings(GuestGuard plugin, Player admin) {
        if (!admin.hasPermission(GuestGuard.PERM_SETTINGS)) return;
        Menu m = new Menu(plugin, 4, "GuestGuard - Settings");
        m.drawSettings(admin);
        admin.openInventory(m.inventory);
    }

    private void drawSettings(Player admin) {
        int slot = 0;
        for (Toggle toggle : TOGGLES) {
            boolean on = plugin.getConfig().getBoolean(toggle.path());
            button(slot++, toggle.icon(), toggle.label() + ": " + (on ? "ON" : "OFF"),
                    on ? NamedTextColor.GREEN : NamedTextColor.RED, t -> {
                        if (lostSettingsRights(admin)) return;
                        plugin.changeSetting(toggle.path(), !on);
                        plugin.getLogger().info(admin.getName() + " set " + toggle.path() + " to " + !on);
                        drawSettings(admin);
                    }, "Click to switch");
        }
        double hours = plugin.trialHours();
        button(slot, Material.EXPERIENCE_BOTTLE, "Trial playtime: " + GuestGuard.trimNumber(hours) + "h",
                NamedTextColor.YELLOW, t -> {
                    if (lostSettingsRights(admin)) return;
                    double changed = Math.max(1, hours + (t.isRightClick() ? -1 : 1));
                    plugin.changeSetting("trial.required-playtime-hours", changed);
                    plugin.getLogger().info(admin.getName() + " set the trial playtime to " + changed + "h");
                    drawSettings(admin);
                }, "Left click: +1h", "Right click: -1h");
        button(31, Material.OAK_DOOR, "Back", NamedTextColor.WHITE, t -> openMain(plugin, admin));
    }

    // ---------------------------------------------------------------- Helpers

    private static boolean lostSettingsRights(Player admin) {
        if (admin.hasPermission(GuestGuard.PERM_SETTINGS)) return false;
        admin.closeInventory();
        return true;
    }

    /** Guests: only online ones. Trial and members: everyone stored in players.yml. */
    private Map<UUID, String> playersOf(Rank rank) {
        Map<UUID, String> out = new LinkedHashMap<>();
        if (rank == Rank.GUEST) {
            Bukkit.getOnlinePlayers().stream().filter(plugin::isGuest)
                    .forEach(p -> out.put(p.getUniqueId(), p.getName()));
        } else {
            plugin.players().forEach((uuid, e) -> {
                if (e.rank() == rank) out.put(uuid, e.name());
            });
        }
        return out;
    }

    private void button(int slot, Material icon, String name, NamedTextColor color, Consumer<ClickType> action, String... lore) {
        ItemStack item = new ItemStack(icon);
        item.editMeta(meta -> {
            meta.displayName(plain(name, color));
            meta.lore(lore(lore));
        });
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    private void head(int slot, UUID uuid, String name, String... lore) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        item.editMeta(SkullMeta.class, meta -> {
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(uuid));
            meta.displayName(plain(name, NamedTextColor.WHITE));
            meta.lore(lore(lore));
        });
        inventory.setItem(slot, item);
    }

    private static List<Component> lore(String... lines) {
        return Arrays.stream(lines).map(l -> plain(l, NamedTextColor.GRAY)).toList();
    }

    private static Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }
}
