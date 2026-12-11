package com.hfturay.battleplugin.commandservice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

import com.hfturay.battleplugin.arenaservice.Arena;
import com.hfturay.battleplugin.arenaservice.ArenaBuilder;
import com.hfturay.battleplugin.arenaservice.ArenaService;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * /arena build [radius]   shows what building an arena where you stand would do (radius 75 if not given)
 * /arena build confirm    builds it (within a minute of /arena build, at the spot and radius you asked for)
 * /arena delete           shows what deleting the arena would do (you must stand at its middle)
 * /arena delete confirm   takes away its barrier wall and quartz floor, and it stops keeping anyone in
 * /arena cancel           stops a build that is running (what is built stays)
 * /arena info             where the arena is
 * /arena tp [player|all]  brings someone (yourself by default, or everyone) to the middle of the arena
 */
public final class ArenaCommand implements CommandExecutor, TabCompleter {

    /** How many blocks the builder looks at each tick. */
    private static final int BLOCKS_PER_TICK = 8000;
    /** How long /arena build confirm waits after /arena build (ticks). */
    private static final int CONFIRM_TICKS = 20 * 60;
    /** The radius a build may ask for. */
    private static final int MIN_RADIUS = 10;
    private static final int MAX_RADIUS = 200;
    /** How close to the arena's middle you must stand to delete it (blocks, sideways). */
    private static final double DELETE_REACH = 3;

    private record Pending(Location at, int radius, int tick) { }

    private final ArenaService arenas;
    private final Map<UUID, Pending> pending = new HashMap<>();
    /** When each admin asked to delete the arena (tick), waiting for /arena delete confirm. */
    private final Map<UUID, Integer> pendingDelete = new HashMap<>();

    public ArenaCommand(ArenaService arenas) {
        this.arenas = arenas;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "info" : args[0].toLowerCase();
        switch (sub) {
            case "build" -> build(sender, args.length > 1 ? args[1] : null);
            case "delete" -> delete(sender, args.length > 1 && args[1].equalsIgnoreCase("confirm"));
            case "cancel" -> {
                if (arenas.cancelBuild()) {
                    sender.sendMessage(Component.text("Arena build stopped. What was built so far stays.", NamedTextColor.YELLOW));
                } else {
                    sender.sendMessage(Component.text("No arena is being built.", NamedTextColor.RED));
                }
            }
            case "info" -> info(sender);
            case "tp" -> tp(sender, args.length > 1 ? args[1] : null);
            default -> sender.sendMessage(Component.text(
                "Usage: /arena build [radius|confirm] | /arena delete [confirm] | /arena cancel | /arena info"
                    + " | /arena tp [player|all]", NamedTextColor.RED));
        }
        return true;
    }

    private void build(CommandSender sender, String option) {
        boolean confirm = option != null && option.equalsIgnoreCase("confirm");
        int radius = Arena.DEFAULT_RADIUS;
        if (option != null && !confirm) {
            try {
                radius = Integer.parseInt(option);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Usage: /arena build [radius]  then  /arena build confirm", NamedTextColor.RED));
                return;
            }
            if (radius < MIN_RADIUS || radius > MAX_RADIUS) {
                sender.sendMessage(Component.text("The radius must be from " + MIN_RADIUS + " to " + MAX_RADIUS + ".",
                    NamedTextColor.RED));
                return;
            }
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Stand where the middle of the arena should be and run this in game.", NamedTextColor.RED));
            return;
        }
        if (arenas.isBuilding()) {
            sender.sendMessage(Component.text("An arena is already being built (/arena cancel to stop it).", NamedTextColor.RED));
            return;
        }
        int now = Bukkit.getCurrentTick();
        if (!confirm) {
            Location at = player.getLocation();
            pending.put(player.getUniqueId(), new Pending(at.clone(), radius, now));
            Arena preview = Arena.at(at, radius);
            int reach = preview.radius() + preview.wallThickness();
            player.sendMessage(Component.text("Build the arena here?", NamedTextColor.GOLD));
            player.sendMessage(Component.text(" Middle: " + preview.centerX() + ", " + preview.floorTop() + ", "
                + preview.centerZ() + " in " + preview.world() + ". Radius " + preview.radius() + ", "
                + preview.floorThickness() + "-deep quartz floor under your feet, " + preview.wallThickness()
                + "-thick barrier wall up to the sky.", NamedTextColor.GRAY));
            player.sendMessage(Component.text(" Everything above your feet within " + reach
                + " blocks is deleted for good, up to the top of the world. Back up the world first.", NamedTextColor.RED));
            if (arenas.arena() != null) {
                player.sendMessage(Component.text(" The current arena stops being the arena (its blocks stay where they are).",
                    NamedTextColor.YELLOW));
            }
            player.sendMessage(Component.text(" Run /arena build confirm within a minute to start.", NamedTextColor.GOLD));
            return;
        }
        Pending asked = pending.remove(player.getUniqueId());
        if (asked == null || now - asked.tick() > CONFIRM_TICKS) {
            player.sendMessage(Component.text("Run /arena build first (where the middle should be), then confirm within a minute.",
                NamedTextColor.RED));
            return;
        }
        ArenaBuilder builder = arenas.build(Arena.at(asked.at(), asked.radius()), player.getUniqueId(), BLOCKS_PER_TICK);
        if (builder == null) {
            player.sendMessage(Component.text("Could not start the build (see the server log).", NamedTextColor.RED));
            return;
        }
        long seconds = builder.totalBlocks() / BLOCKS_PER_TICK / 20 + 1;
        player.sendMessage(Component.text("Building the arena: about " + builder.totalBlocks() + " blocks, roughly "
            + seconds + " seconds. /arena cancel stops it.", NamedTextColor.GREEN));
    }

    private void delete(CommandSender sender, boolean confirm) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Stand at the middle of the arena and run this in game.", NamedTextColor.RED));
            return;
        }
        Arena arena = arenas.arena();
        if (arena == null) {
            sender.sendMessage(Component.text("There is no arena to delete.", NamedTextColor.RED));
            return;
        }
        if (arenas.isBuilding()) {
            sender.sendMessage(Component.text("The arena is being built or deleted right now (/arena cancel to stop that).",
                NamedTextColor.RED));
            return;
        }
        Location at = player.getLocation();
        double dx = at.getX() - (arena.centerX() + 0.5);
        double dz = at.getZ() - (arena.centerZ() + 0.5);
        if (!at.getWorld().getName().equals(arena.world()) || dx * dx + dz * dz > DELETE_REACH * DELETE_REACH) {
            pendingDelete.remove(player.getUniqueId());
            sender.sendMessage(Component.text("Stand at the middle of the arena to delete it: "
                + arena.centerX() + ", " + arena.floorTop() + ", " + arena.centerZ() + " in " + arena.world()
                + " (/arena tp takes you there).", NamedTextColor.RED));
            return;
        }
        int now = Bukkit.getCurrentTick();
        if (!confirm) {
            pendingDelete.put(player.getUniqueId(), now);
            player.sendMessage(Component.text("Delete the arena?", NamedTextColor.GOLD));
            player.sendMessage(Component.text(" Its barrier wall and its " + arena.floorThickness()
                + "-deep quartz floor (radius " + arena.radius() + ") are removed, and it stops keeping anyone in."
                + " The ground it cleared does not come back; with the floor gone there is a "
                + arena.floorThickness() + "-block-deep pit under it.", NamedTextColor.GRAY));
            player.sendMessage(Component.text(" Run /arena delete confirm within a minute.", NamedTextColor.GOLD));
            return;
        }
        Integer asked = pendingDelete.remove(player.getUniqueId());
        if (asked == null || now - asked > CONFIRM_TICKS) {
            player.sendMessage(Component.text("Run /arena delete first, then confirm within a minute.", NamedTextColor.RED));
            return;
        }
        ArenaBuilder remover = arenas.delete(player.getUniqueId(), BLOCKS_PER_TICK);
        if (remover == null) {
            player.sendMessage(Component.text("Could not delete the arena (see the server log).", NamedTextColor.RED));
            return;
        }
        // standing on the floor that is about to go: nothing to break the fall
        player.setFallDistance(0);
        com.hfturay.battleplugin.BattlePlugin.getInstance().getFallImmunityService().grantFallImmunity(player);
        player.sendMessage(Component.text("Deleting the arena. /arena cancel stops it (it stays deleted; only the"
            + " block removal stops).", NamedTextColor.GREEN));
    }

    private void info(CommandSender sender) {
        Arena arena = arenas.arena();
        if (arena == null) {
            sender.sendMessage(Component.text("No arena yet. Stand where its middle should be and run /arena build.", NamedTextColor.YELLOW));
            return;
        }
        sender.sendMessage(Component.text("Arena: middle " + arena.centerX() + ", " + arena.floorTop() + ", "
            + arena.centerZ() + " in " + arena.world() + ", radius " + arena.radius() + ", floor "
            + arena.floorThickness() + " deep, wall " + arena.wallThickness() + " thick"
            + (arenas.isBuilding() ? " (being built now)" : "") + ".", NamedTextColor.GOLD));
    }

    private void tp(CommandSender sender, String who) {
        Arena arena = arenas.arena();
        Location center = arena == null ? null : arena.center();
        if (center == null) {
            sender.sendMessage(Component.text("There is no arena (or its world is not loaded).", NamedTextColor.RED));
            return;
        }
        List<Player> players = new ArrayList<>();
        if (who == null) {
            if (!(sender instanceof Player self)) {
                sender.sendMessage(Component.text("Usage: /arena tp <player|all>", NamedTextColor.RED));
                return;
            }
            players.add(self);
        } else if (who.equalsIgnoreCase("all")) {
            players.addAll(Bukkit.getOnlinePlayers());
        } else {
            Player target = Bukkit.getPlayerExact(who);
            if (target == null) {
                sender.sendMessage(Component.text(who + " is not online.", NamedTextColor.RED));
                return;
            }
            players.add(target);
        }
        for (Player player : players) {
            Location to = center.clone();
            to.setYaw(player.getLocation().getYaw());
            player.teleport(to, PlayerTeleportEvent.TeleportCause.COMMAND);
            player.setFallDistance(0);
        }
        sender.sendMessage(Component.text("Brought " + players.size() + " player" + (players.size() == 1 ? "" : "s")
            + " to the arena.", NamedTextColor.GREEN));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(List.of("build", "delete", "cancel", "info", "tp"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("build")) {
            options.addAll(List.of("confirm", "50", "75", "100"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("delete")) {
            options.add("confirm");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("tp")) {
            options.add("all");
            for (Player player : Bukkit.getOnlinePlayers()) {
                options.add(player.getName());
            }
        }
        String typed = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        options.removeIf(option -> !option.toLowerCase().startsWith(typed));
        return options;
    }
}
