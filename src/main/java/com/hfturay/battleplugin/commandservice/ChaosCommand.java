package com.hfturay.battleplugin.commandservice;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import com.hfturay.battleplugin.chaosservice.ChaosService;

/**
 * /chaos [player] shows chaos. /chaos set|add <player> <amount> (admins) changes it, for testing.
 * /clearchaos [player|all] (admins; also /chaos clear [player|all]) empties the chaos bar: yourself by default.
 */
public final class ChaosCommand implements TabExecutor {
    private final ChaosService chaos;

    public ChaosCommand(ChaosService chaos) {
        this.chaos = chaos;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean clearAlias = command.getName().equalsIgnoreCase("clearchaos");
        if (clearAlias || (args.length >= 1 && args[0].equalsIgnoreCase("clear"))) {
            clear(sender, clearAlias ? args : java.util.Arrays.copyOfRange(args, 1, args.length));
            return true;
        }
        if (args.length >= 3 && (args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("add"))) {
            if (!sender.hasPermission("battleplugin.admin")) {
                sender.sendMessage("You need permission to change chaos.");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage("No online player named " + args[1] + ".");
                return true;
            }
            double amount;
            try {
                amount = Double.parseDouble(args[2]);
            } catch (NumberFormatException e) {
                sender.sendMessage("'" + args[2] + "' is not a number.");
                return true;
            }
            if (args[0].equalsIgnoreCase("set")) {
                chaos.set(target.getUniqueId(), amount);
            } else {
                chaos.add(target.getUniqueId(), amount);
            }
            sender.sendMessage(target.getName() + " now has " + format(chaos.get(target.getUniqueId())) + " chaos.");
            return true;
        }

        Player target;
        if (args.length >= 1) {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage("No online player named " + args[0] + ".");
                return true;
            }
        } else if (sender instanceof Player self) {
            target = self;
        } else {
            sender.sendMessage("Usage: /chaos <player>");
            return true;
        }
        sender.sendMessage(target.getName() + " has " + format(chaos.get(target.getUniqueId())) + " / " + format(chaos.full()) + " chaos.");
        return true;
    }

    /** Empties the chaos of one player (yourself if none is named) or of everyone online ("all"). */
    private void clear(CommandSender sender, String[] args) {
        if (!sender.hasPermission("battleplugin.admin")) {
            sender.sendMessage("You need permission to clear chaos.");
            return;
        }
        List<Player> targets = new ArrayList<>();
        if (args.length >= 1 && args[0].equalsIgnoreCase("all")) {
            targets.addAll(Bukkit.getOnlinePlayers());
        } else if (args.length >= 1) {
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage("No online player named " + args[0] + ".");
                return;
            }
            targets.add(target);
        } else if (sender instanceof Player self) {
            targets.add(self);
        } else {
            sender.sendMessage("Usage: /clearchaos <player|all>");
            return;
        }
        for (Player target : targets) {
            chaos.set(target.getUniqueId(), 0);
        }
        sender.sendMessage(targets.size() == 1 ? "Cleared " + targets.get(0).getName() + "'s chaos."
            : "Cleared the chaos of " + targets.size() + " players.");
    }

    private static String format(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format("%.1f", value);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean clearAlias = command.getName().equalsIgnoreCase("clearchaos");
        if (clearAlias || (args.length >= 1 && args[0].equalsIgnoreCase("clear"))) {
            String typed = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
            if (args.length != (clearAlias ? 1 : 2)) {
                return List.of();
            }
            List<String> names = new ArrayList<>(List.of("all"));
            Bukkit.getOnlinePlayers().forEach(p -> names.add(p.getName()));
            return names.stream().filter(n -> n.toLowerCase().startsWith(typed)).toList();
        }
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("set", "add", "clear"));
            Bukkit.getOnlinePlayers().forEach(p -> options.add(p.getName()));
            return options.stream().filter(o -> o.toLowerCase().startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("add"))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase().startsWith(args[1].toLowerCase())).toList();
        }
        return List.of();
    }
}
