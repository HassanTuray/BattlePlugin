package com.hfturay.battleplugin.commandservice;

import java.util.List;
import java.util.Locale;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import com.hfturay.battleplugin.dummyservice.DummyService;

/**
 * Training dummies, for trying out moves and combos. Anyone may use it.
 *
 *   /dummy spawn [health] [--speed n] [--wander] [--reset [seconds]] [--respawn] [--skin player]
 *   /dummy remove          the one you are looking at, or else the nearest
 *   /dummy remove all
 */
public final class DummyCommand implements TabExecutor {
    private static final String USAGE =
        "Usage: /dummy spawn [health] [--speed n] [--wander] [--reset [seconds]] [--respawn] [--skin player]"
        + "  or  /dummy remove [all]";
    private static final double DEFAULT_HEALTH = 20;
    private static final double DEFAULT_RESET_SECONDS = 10;

    private final DummyService dummies;

    public DummyCommand(DummyService dummies) {
        this.dummies = dummies;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use this.");
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("spawn")) {
            spawn(player, args);
        } else if (args.length >= 1 && args[0].equalsIgnoreCase("remove")) {
            remove(player, args);
        } else {
            player.sendMessage(USAGE);
        }
        return true;
    }

    private void spawn(Player player, String[] args) {
        double health = DEFAULT_HEALTH;
        double speed = 1;
        double resetSeconds = 0;
        boolean wander = false;
        boolean respawn = false;
        OfflinePlayer skin = player;

        int i = 1;
        if (i < args.length && isNumber(args[i])) {
            health = Double.parseDouble(args[i++]);
        }
        while (i < args.length) {
            String flag = args[i++].toLowerCase(Locale.ROOT).replaceFirst("^-+", "");
            String next = i < args.length ? args[i] : null;
            switch (flag) {
                case "wander" -> wander = true;
                case "respawn" -> respawn = true;
                case "reset" -> {
                    resetSeconds = DEFAULT_RESET_SECONDS;
                    if (next != null && isNumber(next)) {
                        resetSeconds = Double.parseDouble(args[i++]);
                        if (resetSeconds < 1 || resetSeconds > 3600) {
                            player.sendMessage("The reset time must be 1 to 3600 seconds.");
                            return;
                        }
                    }
                }
                case "speed" -> {
                    if (next == null || !isNumber(next)) {
                        player.sendMessage("--speed needs a number (1 = a player walking).");
                        return;
                    }
                    speed = Double.parseDouble(args[i++]);
                }
                case "skin" -> {
                    if (next == null) {
                        player.sendMessage("--skin needs a player name.");
                        return;
                    }
                    skin = Bukkit.getPlayerExact(args[i]);
                    if (skin == null) {
                        skin = Bukkit.getOfflinePlayerIfCached(args[i]);
                    }
                    if (skin == null) {
                        player.sendMessage(args[i] + " has never joined this server, so I do not have their skin.");
                        return;
                    }
                    i++;
                }
                default -> {
                    player.sendMessage("Unknown flag '" + args[i - 1] + "'. " + USAGE);
                    return;
                }
            }
        }

        if (health < 1 || health > 1024) {
            player.sendMessage("Health must be 1 to 1024 (20 = 10 hearts).");
            return;
        }
        if (speed < 0.1 || speed > 3) {
            player.sendMessage("Speed must be 0.1 to 3 (1 = a player walking).");
            return;
        }
        if (dummies.count() >= DummyService.MAX_DUMMIES) {
            player.sendMessage("There are already " + DummyService.MAX_DUMMIES + " dummies. /dummy remove all clears them.");
            return;
        }

        DummyService.Settings settings =
            new DummyService.Settings(health, speed, wander, (int) Math.round(resetSeconds * 20), respawn);
        if (!dummies.spawn(settings, spot(player), skin)) {
            player.sendMessage("A dummy could not be spawned there.");
            return;
        }
        player.sendMessage("Spawned a dummy with " + number(health) + " health"
            + (wander ? ", wandering at speed " + number(speed) : ", standing still")
            + (resetSeconds > 0 ? ", back to its spot after " + number(resetSeconds) + "s without a hit" : "")
            + (respawn ? ", respawning" : "") + ".");
    }

    private void remove(Player player, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("all")) {
            player.sendMessage("Removed " + dummies.removeAll() + " dummies.");
            return;
        }
        Entity looked = player.getTargetEntity(30);
        boolean removed = DummyService.isDummy(looked)
            ? dummies.removeNearest(looked.getLocation(), 1)
            : dummies.removeNearest(player.getLocation(), 10);
        player.sendMessage(removed ? "Removed a dummy." : "No dummy within 10 blocks. /dummy remove all removes every one.");
    }

    /** Two blocks in front of the player and facing them, or where they stand if a wall is in the way. */
    private static Location spot(Player player) {
        Location at = player.getLocation();
        Vector forward = at.getDirection().setY(0);
        if (forward.lengthSquared() > 1.0E-6) {
            Location ahead = at.clone().add(forward.normalize().multiply(2));
            if (ahead.getBlock().isPassable() && ahead.clone().add(0, 1, 0).getBlock().isPassable()) {
                at = ahead;
            }
        }
        at.setYaw(at.getYaw() + 180);
        at.setPitch(0);
        return at;
    }

    private static boolean isNumber(String text) {
        return text.matches("[0-9]+(\\.[0-9]+)?|\\.[0-9]+");
    }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return matching(args[0], List.of("spawn", "remove"));
        }
        if (args[0].equalsIgnoreCase("remove")) {
            return args.length == 2 ? matching(args[1], List.of("all")) : List.of();
        }
        if (!args[0].equalsIgnoreCase("spawn")) {
            return List.of();
        }
        String typed = args[args.length - 1];
        String before = args[args.length - 2].toLowerCase(Locale.ROOT);
        if (before.equals("--skin")) {
            return matching(typed, Bukkit.getOnlinePlayers().stream().map(Player::getName).toList());
        }
        if (before.equals("--speed")) {
            return matching(typed, List.of("0.5", "1", "1.5"));
        }
        if (args.length == 2) {
            return matching(typed, List.of("20", "40", "100"));
        }
        return matching(typed, List.of("--speed", "--wander", "--reset", "--respawn", "--skin"));
    }

    private static List<String> matching(String typed, List<String> options) {
        String start = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(start)).toList();
    }
}
