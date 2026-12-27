package dev.community.guestguard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class GuestGuard extends JavaPlugin implements Listener {

    public static final String PERM_TRUSTED = "guestguard.trusted";
    public static final String PERM_ADMIN = "guestguard.admin";
    public static final String HIDE_COORDINATES = "world.hide-coordinates";
    private static final long TICKS_PER_HOUR = 20L * 60 * 60;

    /** Stored data per approved player. playtimeAtApproval is in ticks. */
    public record Entry(String name, Rank rank, long approvedAt, int playtimeAtApproval) { }

    private final Map<UUID, Entry> players = new ConcurrentHashMap<>();
    private final Set<Material> bannedTrialItems = EnumSet.noneOf(Material.class);
    private final MiniMessage mm = MiniMessage.miniMessage();
    private NamespacedKey ownerKey;
    private File dataFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        addNewConfigKeys();
        ownerKey = new NamespacedKey(this, "owner");
        dataFile = new File(getDataFolder(), "players.yml");
        load();
        loadBannedItems();

        var pm = getServer().getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(new GuestListener(this), this);
        pm.registerEvents(new TrialListener(this), this);
        pm.registerEvents(new WorldListener(this), this);
        pm.registerEvents(new MenuListener(this), this);

        GuestCommand cmd = new GuestCommand(this);
        getCommand("guest").setExecutor(cmd);
        getCommand("guest").setTabCompleter(cmd);

        Bukkit.getWorlds().forEach(this::applyGameRules);
        Bukkit.getOnlinePlayers().forEach(this::refresh);

        // Check every minute whether trial players have played long enough
        Bukkit.getScheduler().runTaskTimer(this, this::checkTrials, 20L * 60, 20L * 60);
        getLogger().info(players.size() + " approved players loaded.");
    }

    // ---------------------------------------------------------------- Ranks

    public Rank rank(Player p) {
        if (p.hasPermission(PERM_TRUSTED)) return Rank.MEMBER;
        return rank(p.getUniqueId());
    }

    public Rank rank(UUID uuid) {
        Entry e = players.get(uuid);
        return e == null ? Rank.GUEST : e.rank();
    }

    public boolean isGuest(Player p) {
        return rank(p) == Rank.GUEST;
    }

    public boolean isTrial(Player p) {
        return rank(p) == Rank.TRIAL;
    }

    public Map<UUID, Entry> players() {
        return players;
    }

    public Entry entry(UUID uuid) {
        return players.get(uuid);
    }

    public boolean trialEnabled() {
        return getConfig().getBoolean("trial.enabled") && trialHours() > 0;
    }

    public double trialHours() {
        return getConfig().getDouble("trial.required-playtime-hours");
    }

    /** /guest approve: starts the trial (or makes a member if trials are disabled). */
    public Rank approve(OfflinePlayer op) {
        Rank newRank = trialEnabled() ? Rank.TRIAL : Rank.MEMBER;
        set(op, newRank);
        Player online = op.getPlayer();
        if (online != null) {
            online.sendMessage(newRank == Rank.TRIAL
                    ? msg("approved-trial", online.getName())
                    : msg("approved-member", online.getName()));
        }
        return newRank;
    }

    /** /guest member: full rights immediately. */
    public void makeMember(OfflinePlayer op) {
        set(op, Rank.MEMBER);
        Player online = op.getPlayer();
        if (online != null) online.sendMessage(msg("approved-member", online.getName()));
    }

    public boolean revoke(OfflinePlayer op) {
        boolean existed = players.remove(op.getUniqueId()) != null;
        save();
        Player online = op.getPlayer();
        if (existed && online != null) {
            refresh(online);
            online.sendMessage(msg("revoked", online.getName()));
        }
        return existed;
    }

    private void set(OfflinePlayer op, Rank rank) {
        String name = op.getName() == null ? "?" : op.getName();
        players.put(op.getUniqueId(), new Entry(name, rank, System.currentTimeMillis(), playtime(op)));
        save();
        Player online = op.getPlayer();
        if (online != null) refresh(online);
    }

    // ---------------------------------------------------------------- Trial / playtime

    public int playtime(OfflinePlayer op) {
        try {
            return op.getStatistic(Statistic.PLAY_ONE_MINUTE); // despite the name: ticks
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    /** Remaining trial playtime in ticks (0 = done). */
    public long remainingTrialTicks(OfflinePlayer op) {
        Entry e = players.get(op.getUniqueId());
        if (e == null || e.rank() != Rank.TRIAL) return 0;
        long required = (long) (trialHours() * TICKS_PER_HOUR);
        long played = playtime(op) - (long) e.playtimeAtApproval();
        return Math.max(0, required - played);
    }

    public static String formatTicks(long ticks) {
        long minutes = ticks / 20 / 60;
        return (minutes / 60) + "h " + (minutes % 60) + "min";
    }

    private void checkTrials() {
        if (!trialEnabled()) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (rank(p.getUniqueId()) == Rank.TRIAL && remainingTrialTicks(p) == 0) {
                set(p, Rank.MEMBER);
                p.sendMessage(msg("trial-finished", p.getName()));
                getLogger().info(p.getName() + " finished the trial period and is now a member.");
            }
        }
    }

    // ---------------------------------------------------------------- Display

    /** Sets tab prefix and food level according to the rank. */
    public void refresh(Player p) {
        Rank r = rank(p);
        String prefix = switch (r) {
            case GUEST -> getConfig().getString("guest.tab-prefix", "");
            case TRIAL -> getConfig().getString("trial.tab-prefix", "");
            case MEMBER -> null;
        };
        p.playerListName(prefix == null ? null : mm.deserialize(prefix).append(Component.text(p.getName())));
        if (r == Rank.GUEST && getConfig().getBoolean("guest.no-hunger")) {
            p.setFoodLevel(20);
            p.setSaturation(20f);
        }
        if (r == Rank.GUEST && getConfig().getBoolean("guest.mobs-ignore-guests")) {
            // Mobs that were already hunting the player would otherwise keep going
            for (Entity e : p.getNearbyEntities(64, 64, 64)) {
                if (e instanceof Mob mob && p.equals(mob.getTarget())) mob.setTarget(null);
            }
        }
    }

    public Component msg(String key, String name) {
        String raw = getConfig().getString("messages." + key, key)
                .replace("{name}", "<name>")
                .replace("{hours}", "<hours>");
        TagResolver tags = TagResolver.resolver(
                Placeholder.unparsed("name", name),
                Placeholder.unparsed("hours", trimNumber(trialHours())));
        return mm.deserialize(raw, tags);
    }

    static String trimNumber(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    // ---------------------------------------------------------------- Container ownership

    public NamespacedKey ownerKey() {
        return ownerKey;
    }

    public void setOwner(Block b, UUID owner) {
        BlockState state = b.getState();
        if (state instanceof TileState ts) {
            ts.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, owner.toString());
            ts.update();
        }
    }

    public boolean isOwnedBy(Block b, UUID uuid) {
        if (!(b.getState(false) instanceof TileState ts)) return false;
        String owner = ts.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        return uuid.toString().equals(owner);
    }

    public Set<Material> bannedTrialItems() {
        return bannedTrialItems;
    }

    private void loadBannedItems() {
        bannedTrialItems.clear();
        for (String s : getConfig().getStringList("trial.banned-items")) {
            Material m = Material.matchMaterial(s);
            if (m == null) getLogger().warning("Unknown material in trial.banned-items: " + s);
            else bannedTrialItems.add(m);
        }
    }

    // ---------------------------------------------------------------- Helpers

    /** The entity behind an attack: the attacker itself or the shooter of a projectile. */
    public static Entity sourceOf(Entity e) {
        if (e instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) return shooter;
        return e;
    }

    // ---------------------------------------------------------------- Game rules

    @EventHandler
    public void onWorldLoad(WorldLoadEvent e) {
        applyGameRules(e.getWorld());
    }

    private void applyGameRules(World w) {
        if (getConfig().getBoolean(HIDE_COORDINATES)) {
            w.setGameRule(GameRule.REDUCED_DEBUG_INFO, true);
        }
    }

    // ---------------------------------------------------------------- Storage

    private void load() {
        players.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = y.getConfigurationSection("players");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                ConfigurationSection p = sec.getConfigurationSection(key);
                if (p == null) continue;
                Rank rank = Rank.valueOf(p.getString("rank", "MEMBER"));
                if (rank == Rank.GUEST) continue;
                players.put(uuid, new Entry(
                        p.getString("name", "?"),
                        rank,
                        p.getLong("approved-at"),
                        p.getInt("playtime-at-approval")));
            } catch (IllegalArgumentException ex) {
                getLogger().warning("Invalid entry in players.yml: " + key);
            }
        }
    }

    private synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        players.forEach((uuid, e) -> {
            String base = "players." + uuid + ".";
            y.set(base + "name", e.name());
            y.set(base + "rank", e.rank().name());
            y.set(base + "approved-at", e.approvedAt());
            y.set(base + "playtime-at-approval", e.playtimeAtApproval());
        });
        try {
            y.save(dataFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save players.yml: " + ex.getMessage());
        }
    }

    /** Writes settings that are new in this version into an existing config.yml. */
    private void addNewConfigKeys() {
        getConfig().options().copyDefaults(true);
        saveConfig();
    }

    /** Used by the menu: changes one setting, saves it and applies it right away. */
    public void changeSetting(String path, Object value) {
        getConfig().set(path, value);
        saveConfig();
        if (path.equals(HIDE_COORDINATES)) {
            Bukkit.getWorlds().forEach(w -> w.setGameRule(GameRule.REDUCED_DEBUG_INFO, (Boolean) value));
        }
        Bukkit.getOnlinePlayers().forEach(this::refresh);
    }

    public void reload() {
        reloadConfig();
        getConfig().options().copyDefaults(true);
        load();
        loadBannedItems();
        Bukkit.getWorlds().forEach(this::applyGameRules);
        Bukkit.getOnlinePlayers().forEach(this::refresh);
    }
}
