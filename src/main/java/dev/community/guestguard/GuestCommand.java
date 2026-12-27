package dev.community.guestguard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public final class GuestCommand implements TabExecutor {

    private static final List<String> ADMIN_SUBS = List.of("gui", "approve", "member", "revoke", "info", "list", "reload");

    private final GuestGuard plugin;

    public GuestCommand(GuestGuard plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase();

        if (sub.equals("status")) {
            if (s instanceof Player p) showInfo(s, p);
            else s.sendMessage(text("Usage: /guest <gui|approve|member|revoke|info|list|reload> [player]", NamedTextColor.YELLOW));
            return true;
        }
        if (!s.hasPermission(GuestGuard.PERM_ADMIN)) {
            s.sendMessage(text("You don't have permission. Use /guest status to see your own rank.", NamedTextColor.RED));
            return true;
        }

        switch (sub) {
            case "gui" -> {
                if (s instanceof Player p) Menu.openMain(plugin, p);
                else s.sendMessage(text("The menu can only be opened in-game.", NamedTextColor.RED));
            }
            case "approve" -> {
                OfflinePlayer t = find(s, args);
                if (t == null) return true;
                Rank r = plugin.approve(t);
                s.sendMessage(text(t.getName() + " was approved" + (r == Rank.TRIAL
                        ? " and is now on trial (" + GuestGuard.formatTicks(plugin.remainingTrialTicks(t)) + " playtime)."
                        : " as a full member."), NamedTextColor.GREEN));
                plugin.getLogger().info(s.getName() + " approved " + t.getName() + " (" + r + ")");
            }
            case "member" -> {
                OfflinePlayer t = find(s, args);
                if (t == null) return true;
                plugin.makeMember(t);
                s.sendMessage(text(t.getName() + " is now a full member.", NamedTextColor.GREEN));
                plugin.getLogger().info(s.getName() + " made " + t.getName() + " a member");
            }
            case "revoke" -> {
                OfflinePlayer t = find(s, args);
                if (t == null) return true;
                if (plugin.revoke(t)) {
                    s.sendMessage(text(t.getName() + " is a guest again.", NamedTextColor.YELLOW));
                    plugin.getLogger().info(s.getName() + " revoked " + t.getName());
                } else {
                    s.sendMessage(text(t.getName() + " was not approved.", NamedTextColor.GRAY));
                }
            }
            case "info" -> {
                OfflinePlayer t = find(s, args);
                if (t != null) showInfo(s, t);
            }
            case "list" -> {
                List<String> trial = new ArrayList<>(), members = new ArrayList<>();
                plugin.players().values().forEach(e ->
                        (e.rank() == Rank.TRIAL ? trial : members).add(e.name()));
                String guests = Bukkit.getOnlinePlayers().stream()
                        .filter(plugin::isGuest).map(Player::getName).collect(Collectors.joining(", "));
                s.sendMessage(line("Members (" + members.size() + "): ", String.join(", ", members), NamedTextColor.GREEN));
                s.sendMessage(line("Trial (" + trial.size() + "): ", String.join(", ", trial), NamedTextColor.AQUA));
                s.sendMessage(line("Guests online: ", guests, NamedTextColor.GOLD));
            }
            case "reload" -> {
                if (!s.hasPermission(GuestGuard.PERM_SETTINGS)) {
                    s.sendMessage(text("You don't have permission to change settings.", NamedTextColor.RED));
                    return true;
                }
                String broken = plugin.reload();
                s.sendMessage(broken == null
                        ? text("GuestGuard reloaded.", NamedTextColor.GREEN)
                        : text(broken + " contains an error. Nothing was changed, please fix the file first.", NamedTextColor.RED));
            }
            default -> s.sendMessage(text("Unknown subcommand. /guest <" + String.join("|", ADMIN_SUBS) + "|status>",
                    NamedTextColor.RED));
        }
        return true;
    }

    private void showInfo(CommandSender s, OfflinePlayer t) {
        Rank r = t instanceof Player p ? plugin.rank(p) : plugin.rank(t.getUniqueId());
        s.sendMessage(line(t.getName() + ": ", r.name(), NamedTextColor.YELLOW));
        if (r == Rank.TRIAL) {
            s.sendMessage(line("Trial playtime left: ", GuestGuard.formatTicks(plugin.remainingTrialTicks(t)),
                    NamedTextColor.AQUA));
        }
    }

    private OfflinePlayer find(CommandSender s, String[] args) {
        if (args.length < 2) {
            s.sendMessage(text("Please specify a player name.", NamedTextColor.RED));
            return null;
        }
        Player online = Bukkit.getPlayerExact(args[1]);
        if (online != null) return online;
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(args[1]);
        if (cached == null) {
            s.sendMessage(text("Unknown player – they must have joined the server at least once.", NamedTextColor.RED));
        }
        return cached;
    }

    private static Component text(String t, NamedTextColor c) {
        return Component.text(t, c);
    }

    private static Component line(String label, String value, NamedTextColor c) {
        return Component.text(label, c).append(Component.text(value.isEmpty() ? "-" : value, NamedTextColor.WHITE));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        boolean admin = s.hasPermission(GuestGuard.PERM_ADMIN);
        if (args.length == 1) {
            out.add("status");
            if (admin) out.addAll(ADMIN_SUBS);
            out.removeIf(o -> !o.startsWith(args[0].toLowerCase()));
        } else if (args.length == 2 && admin) {
            switch (args[0].toLowerCase()) {
                case "approve" -> Bukkit.getOnlinePlayers().stream()
                        .filter(plugin::isGuest).map(Player::getName).forEach(out::add);
                case "member" -> Bukkit.getOnlinePlayers().stream()
                        .filter(p -> plugin.rank(p) != Rank.MEMBER).map(Player::getName).forEach(out::add);
                case "revoke", "info" -> plugin.players().values().forEach(e -> out.add(e.name()));
                default -> { }
            }
            out.removeIf(n -> !n.toLowerCase().startsWith(args[1].toLowerCase()));
        }
        return out;
    }
}
