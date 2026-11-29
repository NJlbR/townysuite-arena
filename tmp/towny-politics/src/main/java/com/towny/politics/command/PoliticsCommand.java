package com.towny.politics.command;

import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.towny.politics.TownyPoliticsPlugin;
import com.towny.politics.gui.PoliticsMenu;
import com.towny.politics.manager.PoliticsManager;
import com.towny.politics.manager.PoliticsManager.Candidate;
import com.towny.politics.manager.PoliticsManager.Government;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class PoliticsCommand implements CommandExecutor, TabCompleter {
    private final TownyPoliticsPlugin plugin;
    private final PoliticsManager manager;
    private final PoliticsMenu menu;
    private final DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());

    public PoliticsCommand(TownyPoliticsPlugin plugin, PoliticsManager manager, PoliticsMenu menu) {
        this.plugin = plugin; this.manager = manager; this.menu = menu;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("admin")) return admin(sender, args);
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("townypolitics.admin")) return deny(sender);
            plugin.reloadConfig(); sender.sendMessage(ChatColor.GREEN + "Конфигурация TownyPolitics перезагружена."); return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Эта команда доступна только в игре. Список админ-команд: /townypolitics admin help.");
            return true;
        }
        if (!sender.hasPermission("townypolitics.use")) return deny(sender);
        Town town = manager.getPlayerTown(player);
        if (town == null) {
            player.sendMessage(ChatColor.RED + "Сначала вступите в город Towny.");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("campaign")) {
            menu.openTown(player, town, 0);
            player.sendMessage(ChatColor.YELLOW + "Чтобы написать или изменить самопрезентацию, нажмите книгу в меню.");
            return true;
        }
        menu.openTown(player, town, 0);
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("townypolitics.admin")) return deny(sender);
        if (args.length < 2 || args[1].equalsIgnoreCase("help")) {
            sender.sendMessage(ChatColor.GOLD + "Команды администратора TownyPolitics:");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin list");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin status <town>");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin mode <town> <monarchy|republic>");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin election <start|end|cancel|reset|ballot> <town> [candidate]");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin tenure <town> <resident> <days>");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin presentation <town> <resident> <text>");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin mayor <town> <resident>");
            sender.sendMessage(ChatColor.YELLOW + "/townypolitics admin reset <town>");
            return true;
        }
        String action = args[1].toLowerCase();
        if (action.equals("list")) {
            for (Town town : manager.towns()) {
                String state = manager.isElectionActive(town) ? "§aВЫБОРЫ ОТКРЫТЫ до " + dateFormat.format(Instant.ofEpochMilli(manager.electionEnd(town)))
                        : (manager.isRepublic(town) ? "следующие выборы " + dateFormat.format(Instant.ofEpochMilli(manager.nextElection(town))) : "стандартная монархия Towny");
                sender.sendMessage("§e" + town.getName() + " §7— §f" + manager.government(town) + "§7; " + state);
            }
            return true;
        }
        if (action.equals("reload")) {
            plugin.reloadConfig(); sender.sendMessage(ChatColor.GREEN + "Конфигурация TownyPolitics перезагружена."); return true;
        }
        if (action.equals("mode")) {
            if (args.length < 4) return usage(sender, "/townypolitics admin mode <town> <monarchy|republic>");
            Town town = town(sender, args[2]); if (town == null) return true;
            Government government;
            try { government = Government.valueOf(args[3].toUpperCase()); }
            catch (IllegalArgumentException ex) { return usage(sender, "Выберите MONARCHY или REPUBLIC."); }
            manager.setGovernment(town, government);
            sender.sendMessage(ChatColor.GREEN + town.getName() + " — новый строй: " + government + ".");
            return true;
        }
        if (action.equals("status")) {
            if (args.length < 3) return usage(sender, "/townypolitics admin status <town>");
            Town town = town(sender, args[2]); if (town == null) return true;
            sendStatus(sender, town); return true;
        }
        if (action.equals("election")) return electionAdmin(sender, args);
        if (action.equals("tenure")) {
            if (args.length < 5) return usage(sender, "/townypolitics admin tenure <town> <resident> <days>");
            Town town = town(sender, args[2]); if (town == null) return true;
            Resident resident = manager.findResident(args[3]);
            if (resident == null || !town.hasResident(resident)) return usage(sender, "Этот житель не состоит в указанном городе.");
            try { manager.adminSetResidenceDays(town, resident, Integer.parseInt(args[4])); }
            catch (NumberFormatException ex) { return usage(sender, "Количество дней должно быть целым числом."); }
            sender.sendMessage(ChatColor.GREEN + "Срок проживания " + resident.getName() + " в городе " + town.getName() + " установлен: " + args[4] + " дн.");
            return true;
        }
        if (action.equals("presentation")) {
            if (args.length < 5) return usage(sender, "/townypolitics admin presentation <town> <resident> <text>");
            Town town = town(sender, args[2]); if (town == null) return true;
            Resident resident = manager.findResident(args[3]);
            if (resident == null || !town.hasResident(resident)) return usage(sender, "Этот житель не состоит в указанном городе.");
            manager.adminSetPresentation(town, resident, String.join(" ", Arrays.copyOfRange(args, 4, args.length)));
            sender.sendMessage(ChatColor.GREEN + "Сохранена тестовая самопрезентация игрока " + resident.getName() + ".");
            return true;
        }
        if (action.equals("mayor")) {
            if (args.length < 4) return usage(sender, "/townypolitics admin mayor <town> <resident>");
            Town town = town(sender, args[2]); if (town == null) return true;
            Resident resident = manager.findResident(args[3]);
            if (resident == null || !town.hasResident(resident)) return usage(sender, "Этот житель не состоит в указанном городе.");
            sender.sendMessage(manager.changeMayor(town, resident) ? ChatColor.GREEN + "Новым мэром назначен " + resident.getName() + "." : ChatColor.RED + "Не удалось изменить мэра.");
            return true;
        }
        if (action.equals("reset")) {
            if (args.length < 3) return usage(sender, "/townypolitics admin reset <town>");
            Town town = town(sender, args[2]); if (town == null) return true;
            manager.resetTown(town);
            sender.sendMessage(ChatColor.GREEN + "Данные TownyPolitics для города «" + town.getName() + "» сброшены; включена стандартная монархия Towny.");
            return true;
        }
        sender.sendMessage(ChatColor.RED + "Unknown admin command. Use /townypolitics admin help.");
        return true;
    }

    private boolean electionAdmin(CommandSender sender, String[] args) {
        if (args.length < 4) return usage(sender, "/townypolitics admin election <start|end|cancel|reset|ballot> <town> [candidate]");
        String operation = args[2].toLowerCase();
        Town town = town(sender, args[3]); if (town == null) return true;
        switch (operation) {
            case "start" -> sender.sendMessage(manager.startElection(town, true) ? ChatColor.GREEN + "Принудительные выборы начаты в городе " + town.getName() + "." : ChatColor.RED + "Не удалось начать выборы: установите республиканский строй и убедитесь, что выборы не открыты.");
            case "end" -> sender.sendMessage(manager.finishElection(town, true) ? ChatColor.GREEN + "Выборы завершены, результаты раскрыты." : ChatColor.RED + "Сейчас нет открытых выборов.");
            case "cancel", "reset" -> { manager.cancelElection(town); sender.sendMessage(ChatColor.YELLOW + "Выборы отменены/сброшены; бюллетени удалены, расписание запущено заново."); }
            case "ballot" -> {
                if (args.length < 5) return usage(sender, "/townypolitics admin election ballot <town> <candidate>");
                Resident candidate = manager.findResident(args[4]);
                if (candidate == null) return usage(sender, "Кандидат не найден.");
                manager.addTestBallot(town, candidate.getUUID());
                sender.sendMessage(ChatColor.GREEN + "Добавлен один анонимный тестовый голос, если кандидат есть в текущем бюллетене.");
            }
            default -> sender.sendMessage(ChatColor.RED + "Доступно: start, end, cancel, reset, ballot.");
        }
        return true;
    }

    private void sendStatus(CommandSender sender, Town town) {
        sender.sendMessage(ChatColor.GOLD + "TownyPolitics — " + town.getName());
        sender.sendMessage("§7Строй: §f" + manager.government(town));
        sender.sendMessage("§7Мэр: §f" + (town.getMayor() == null ? "не выбран" : town.getMayor().getName()));
        if (manager.isElectionActive(town)) {
            sender.sendMessage("§aВыборы ОТКРЫТЫ до " + dateFormat.format(Instant.ofEpochMilli(manager.electionEnd(town))));
            sender.sendMessage("§7Кандидатов в бюллетене: §f" + manager.candidates(town).size());
            sender.sendMessage("§cЧисло голосов по кандидатам скрыто до конца выборов; эта команда его не раскрывает.");
        } else if (manager.isRepublic(town)) {
            sender.sendMessage("§7Следующие выборы: §f" + dateFormat.format(Instant.ofEpochMilli(manager.nextElection(town))));
            sender.sendMessage("§7Жителей с подходящей самопрезентацией: §f" + manager.eligibleCandidateCount(town));
        }
    }

    private Town town(CommandSender sender, String name) {
        Town town = manager.findTown(name);
        if (town == null) sender.sendMessage(ChatColor.RED + "Город не найден: " + name);
        return town;
    }

    private boolean deny(CommandSender sender) { sender.sendMessage(ChatColor.RED + "У вас нет прав на использование TownyPolitics."); return true; }
    private boolean usage(CommandSender sender, String message) { sender.sendMessage(ChatColor.RED + message); return true; }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("townypolitics.admin")) return Collections.emptyList();
        if (args.length == 1) return starts(Arrays.asList("admin", "campaign", "reload"), args[0]);
        if (args.length == 2 && args[0].equalsIgnoreCase("admin")) return starts(Arrays.asList("help", "list", "status", "mode", "election", "tenure", "presentation", "mayor", "reset", "reload"), args[1]);
        if (args.length == 3 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("election")) return starts(Arrays.asList("start", "end", "cancel", "reset", "ballot"), args[2]);
        if (args.length == 3 && args[0].equalsIgnoreCase("admin")) {
            List<String> towns = new ArrayList<>(); for (Town town : manager.towns()) towns.add(town.getName());
            return starts(towns, args[2]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("mode")) return starts(Arrays.asList("monarchy", "republic"), args[3]);
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("election")) {
            List<String> towns = new ArrayList<>(); for (Town town : manager.towns()) towns.add(town.getName());
            return starts(towns, args[3]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("mayor")) return residentNames(args[2], args[3]);
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && (args[1].equalsIgnoreCase("tenure") || args[1].equalsIgnoreCase("presentation"))) return residentNames(args[2], args[3]);
        if (args.length == 5 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("election") && args[2].equalsIgnoreCase("ballot")) return residentNames(args[3], args[4]);
        return Collections.emptyList();
    }

    private List<String> residentNames(String townName, String prefix) {
        Town town = manager.findTown(townName);
        if (town == null) return Collections.emptyList();
        List<String> names = new ArrayList<>();
        for (Resident resident : town.getResidents()) names.add(resident.getName());
        return starts(names, prefix);
    }

    private List<String> starts(List<String> values, String prefix) {
        String lower = prefix.toLowerCase();
        List<String> result = new ArrayList<>();
        for (String value : values) if (value.toLowerCase().startsWith(lower)) result.add(value);
        return result;
    }
}
