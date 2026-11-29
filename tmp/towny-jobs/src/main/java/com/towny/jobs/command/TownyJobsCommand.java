package com.towny.jobs.command;

import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.towny.jobs.TownyJobsPlugin;
import com.towny.jobs.manager.TownyJobsManager;
import com.towny.jobs.manager.TownyJobsManager.JobRole;
import com.towny.jobs.manager.TownyJobsManager.PayrollPreview;
import com.towny.jobs.manager.TownyJobsManager.PayrollResult;
import com.towny.jobs.manager.TownyJobsManager.TestTransferResult;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class TownyJobsCommand implements CommandExecutor, TabCompleter {
    private final TownyJobsPlugin plugin;
    private final TownyJobsManager manager;

    public TownyJobsCommand(TownyJobsPlugin plugin) {
        this.plugin = plugin;
        this.manager = plugin.getManager();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("admin")) return handleAdmin(sender, args);
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("townyjobs.admin")) return deny(sender);
            plugin.reloadConfig();
            manager.syncOnlinePlayers();
            sender.sendMessage(ChatColor.GREEN + "Конфигурация TownyJobs перезагружена.");
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Открыть меню работ может только игрок.");
            return true;
        }
        if (!sender.hasPermission("townyjobs.use")) return deny(sender);
        plugin.getMenu().open(player);
        return true;
    }

    private boolean handleAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("townyjobs.admin")) return deny(sender);
        if (args.length < 2 || args[1].equalsIgnoreCase("help")) {
            help(sender);
            return true;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "help" -> help(sender);
            case "reload" -> {
                plugin.reloadConfig();
                manager.syncOnlinePlayers();
                sender.sendMessage(ChatColor.GREEN + "Конфигурация TownyJobs перезагружена.");
            }
            case "list" -> listTowns(sender);
            case "status" -> {
                if (!require(sender, args, 3, "/townyjobs admin status <город>")) return true;
                Town town = town(sender, args[2]);
                if (town != null) showStatus(sender, town);
            }
            case "roles" -> {
                if (!require(sender, args, 3, "/townyjobs admin roles <город>")) return true;
                Town town = town(sender, args[2]);
                if (town != null) showRoles(sender, town);
            }
            case "salary" -> setSalary(sender, args);
            case "role" -> changeRole(sender, args);
            case "payroll" -> setTownToggle(sender, args, true);
            case "builder" -> setTownToggle(sender, args, false);
            case "quota" -> setQuota(sender, args);
            case "preview" -> previewPayroll(sender, args);
            case "runpayroll" -> runPayroll(sender, args);
            case "salarytest" -> testSalary(sender, args);
            default -> {
                sender.sendMessage(ChatColor.RED + "Неизвестная команда. Используйте /townyjobs admin help.");
                return true;
            }
        }
        return true;
    }

    private void help(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "Админ-команды TownyJobs:");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin list — список городов");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin status <город> — казна и настройки выплат");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin roles <город> — роли, зарплаты и назначения");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin role <город> <житель> <роль> <on|off|toggle>");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin salary <город> <роль> <сумма>");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin payroll <город> <on|off>");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin builder <город> <on|off>");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin quota <город> <блоков-в-день>");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin preview <город> — предпросмотр ближайшей выплаты");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin runpayroll <город> confirm — принудительная реальная выплата");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin salarytest <город> <житель> <сумма> confirm — разовый реальный перевод");
        sender.sendMessage(ChatColor.YELLOW + "/townyjobs admin reload");
        sender.sendMessage(ChatColor.GRAY + "Выплаты списываются из казны города; принудительные переводы требуют confirm.");
    }

    private void listTowns(CommandSender sender) {
        for (Town town : manager.getTowns()) {
            String state = manager.isPayrollEnabled(town) ? "§aзарплаты включены" : "§7зарплаты выключены";
            sender.sendMessage("§e" + town.getName() + " §7— " + state + "§7, мэр: §f"
                    + (town.getMayor() == null ? "не назначен" : town.getMayor().getName()));
        }
    }

    private void showStatus(CommandSender sender, Town town) {
        PayrollPreview preview = manager.previewPayroll(town, LocalDate.now().minusDays(1));
        double balance;
        try { balance = town.getAccount().getHoldingBalance(); }
        catch (Throwable error) { balance = 0.0; }
        sender.sendMessage(ChatColor.GOLD + "TownyJobs — " + town.getName());
        sender.sendMessage("§7Мэр: §f" + (town.getMayor() == null ? "не назначен" : town.getMayor().getName()));
        sender.sendMessage("§7Казна: §e" + money(balance));
        sender.sendMessage("§7Ежедневный payroll: " + (manager.isPayrollEnabled(town) ? "§aвключён" : "§cвыключен"));
        sender.sendMessage("§7Обязанность строителя: " + (manager.isBuilderDutyEnabled(town) ? "§aвключена" : "§cвыключена"));
        sender.sendMessage("§7Норма строителя: §f" + manager.getBuilderQuota(town) + " блоков/день");
        sender.sendMessage("§7Предпросмотр за " + preview.day + ": §f" + preview.payees + " получателей, " + money(preview.total));
        sender.sendMessage("§7Проверка казны: " + (preview.sufficient ? "§aдостаточно" : "§cне хватает"));
    }

    private void showRoles(CommandSender sender, Town town) {
        sender.sendMessage(ChatColor.GOLD + "Роли TownyJobs — " + town.getName());
        for (JobRole role : manager.getRoles()) {
            int assigned = 0;
            for (Resident resident : manager.getResidents(town)) {
                if (manager.hasRole(town, resident.getUUID(), role.id)) assigned++;
            }
            sender.sendMessage("§e" + role.id + " §7(§f" + role.displayName + "§7): §f" + money(manager.getSalary(town, role.id))
                    + "§7/день, назначено: §f" + assigned + "§7, rank: §f" + (role.townyRank.isBlank() ? "—" : role.townyRank));
        }
    }

    private void setSalary(CommandSender sender, String[] args) {
        if (!require(sender, args, 5, "/townyjobs admin salary <город> <роль> <сумма>")) return;
        Town town = town(sender, args[2]);
        if (town == null) return;
        JobRole role = manager.getRole(args[3]);
        if (role == null) { sender.sendMessage(ChatColor.RED + "Неизвестная роль: " + args[3]); return; }
        double amount;
        try { amount = Double.parseDouble(args[4]); }
        catch (NumberFormatException error) { sender.sendMessage(ChatColor.RED + "Сумма должна быть числом."); return; }
        if (!Double.isFinite(amount) || amount < 0) { sender.sendMessage(ChatColor.RED + "Сумма должна быть неотрицательной и конечной."); return; }
        manager.setSalary(town, role.id, amount);
        sender.sendMessage(ChatColor.GREEN + "Зарплата роли " + role.displayName + " в городе " + town.getName() + " установлена: " + money(manager.getSalary(town, role.id)) + "/день.");
    }

    private void changeRole(CommandSender sender, String[] args) {
        if (!require(sender, args, 6, "/townyjobs admin role <город> <житель> <роль> <on|off|toggle>")) return;
        Town town = town(sender, args[2]);
        if (town == null) return;
        Resident resident = findResidentInTown(town, args[3]);
        if (resident == null) { sender.sendMessage(ChatColor.RED + "Этот житель не состоит в городе."); return; }
        JobRole role = manager.getRole(args[4]);
        if (role == null) { sender.sendMessage(ChatColor.RED + "Неизвестная роль: " + args[4]); return; }
        boolean currentlyAssigned = manager.hasRole(town, resident.getUUID(), role.id);
        String operation = args[5].toLowerCase(Locale.ROOT);
        boolean shouldAssign;
        if (operation.equals("toggle")) shouldAssign = !currentlyAssigned;
        else if (operation.equals("on") || operation.equals("true")) shouldAssign = true;
        else if (operation.equals("off") || operation.equals("false")) shouldAssign = false;
        else { sender.sendMessage(ChatColor.RED + "Укажите on, off или toggle."); return; }
        if (currentlyAssigned != shouldAssign) manager.toggleRole(town, resident, role.id);
        sender.sendMessage(ChatColor.GREEN + (shouldAssign ? "Роль назначена: " : "Роль снята: ") + role.displayName + " → " + resident.getName() + ".");
    }

    private void setTownToggle(CommandSender sender, String[] args, boolean payroll) {
        if (!require(sender, args, 4, "/townyjobs admin " + (payroll ? "payroll" : "builder") + " <город> <on|off>")) return;
        Town town = town(sender, args[2]);
        if (town == null) return;
        Boolean enabled = parseToggle(args[3]);
        if (enabled == null) { sender.sendMessage(ChatColor.RED + "Укажите on или off."); return; }
        if (payroll) manager.setPayrollEnabled(town, enabled);
        else manager.setBuilderDutyEnabled(town, enabled);
        sender.sendMessage(ChatColor.GREEN + (payroll ? "Ежедневный payroll " : "Обязанность строителя ")
                + (enabled ? "включён" : "выключен") + " для " + town.getName() + ".");
    }

    private void setQuota(CommandSender sender, String[] args) {
        if (!require(sender, args, 4, "/townyjobs admin quota <город> <блоков-в-день>")) return;
        Town town = town(sender, args[2]);
        if (town == null) return;
        int quota;
        try { quota = Integer.parseInt(args[3]); }
        catch (NumberFormatException error) { sender.sendMessage(ChatColor.RED + "Норма должна быть целым числом."); return; }
        if (quota < 0) { sender.sendMessage(ChatColor.RED + "Норма не может быть отрицательной."); return; }
        manager.setBuilderQuota(town, quota);
        sender.sendMessage(ChatColor.GREEN + "Норма строителя для " + town.getName() + " установлена: " + quota + " блоков/день.");
    }

    private void previewPayroll(CommandSender sender, String[] args) {
        if (!require(sender, args, 3, "/townyjobs admin preview <город>")) return;
        Town town = town(sender, args[2]);
        if (town == null) return;
        PayrollPreview preview = manager.previewPayroll(town, LocalDate.now().minusDays(1));
        sender.sendMessage(ChatColor.GOLD + "Предпросмотр зарплат " + town.getName() + " за " + preview.day + ":");
        sender.sendMessage("§7Режим payroll: " + (preview.enabled ? "§aвключён" : "§cвыключен"));
        sender.sendMessage("§7Получателей: §f" + preview.payees + "§7; сумма: §e" + money(preview.total));
        sender.sendMessage("§7Казна: §e" + money(preview.treasury) + "§7; средств хватит: " + (preview.sufficient ? "§aда" : "§cнет"));
        sender.sendMessage("§7День уже обработан: " + (preview.processed ? "§cда" : "§aнет"));
    }

    private void runPayroll(CommandSender sender, String[] args) {
        if (!require(sender, args, 4, "/townyjobs admin runpayroll <город> confirm")) return;
        if (!args[3].equalsIgnoreCase("confirm")) { sender.sendMessage(ChatColor.RED + "Для реального принудительного перевода добавьте confirm."); return; }
        Town town = town(sender, args[2]);
        if (town == null) return;
        PayrollResult result = manager.runPayrollNow(town, true);
        switch (result) {
            case PAID -> sender.sendMessage(ChatColor.GREEN + "Принудительная выплата за расчётный день выполнена.");
            case PARTIAL -> sender.sendMessage(ChatColor.RED + "Выплата завершилась частично; проверьте логи экономики и TownyJobs.");
            case NO_PAYOUTS -> sender.sendMessage(ChatColor.YELLOW + "Нет назначенных зарплат для выплаты за расчётный день.");
            case ALREADY_PROCESSED -> sender.sendMessage(ChatColor.RED + "Payroll за расчётный день уже обработан; повторная выплата заблокирована.");
            case INSUFFICIENT_TREASURY -> sender.sendMessage(ChatColor.RED + "Казны не хватает на полный payroll; выплаты не произведены.");
            case DISABLED -> sender.sendMessage(ChatColor.RED + "Payroll отключён.");
            default -> sender.sendMessage(ChatColor.RED + "Не удалось завершить payroll; проверьте консоль сервера.");
        }
    }

    private void testSalary(CommandSender sender, String[] args) {
        if (!require(sender, args, 6, "/townyjobs admin salarytest <город> <житель> <сумма> confirm")) return;
        if (!args[5].equalsIgnoreCase("confirm")) { sender.sendMessage(ChatColor.RED + "Для реального перевода добавьте confirm."); return; }
        Town town = town(sender, args[2]);
        if (town == null) return;
        Resident resident = findResidentInTown(town, args[3]);
        if (resident == null) { sender.sendMessage(ChatColor.RED + "Этот житель не состоит в городе."); return; }
        double amount;
        try { amount = Double.parseDouble(args[4]); }
        catch (NumberFormatException error) { sender.sendMessage(ChatColor.RED + "Сумма должна быть числом."); return; }
        TestTransferResult result = manager.testSalaryTransfer(town, resident, amount);
        switch (result) {
            case PAID -> sender.sendMessage(ChatColor.GREEN + "Тестовая зарплата " + money(amount) + " переведена " + resident.getName() + " из казны " + town.getName() + ".");
            case INSUFFICIENT_TREASURY -> sender.sendMessage(ChatColor.RED + "В казне недостаточно средств; перевод не выполнен.");
            case DEPOSIT_FAILED_REFUNDED -> sender.sendMessage(ChatColor.RED + "Счёт жителя не принял перевод; средства возвращены в казну.");
            case REFUND_FAILED -> sender.sendMessage(ChatColor.DARK_RED + "Критическая ошибка: не удалось зачислить жителю или вернуть в казну сумму. Срочно проверьте логи и счета Towny.");
            case WITHDRAW_FAILED -> sender.sendMessage(ChatColor.RED + "Не удалось списать тестовую сумму из казны.");
            case INVALID -> sender.sendMessage(ChatColor.RED + "Проверьте жителя и введите положительную сумму.");
            default -> sender.sendMessage(ChatColor.RED + "Тест перевода завершился ошибкой; проверьте консоль.");
        }
    }

    private Town town(CommandSender sender, String name) {
        Town town = manager.findTown(name);
        if (town == null) sender.sendMessage(ChatColor.RED + "Город не найден: " + name);
        return town;
    }

    private Resident findResidentInTown(Town town, String name) {
        for (Resident resident : manager.getResidents(town)) if (resident.getName().equalsIgnoreCase(name)) return resident;
        return null;
    }

    private boolean require(CommandSender sender, String[] args, int length, String usage) {
        if (args.length >= length) return true;
        sender.sendMessage(ChatColor.RED + "Использование: " + usage);
        return false;
    }

    private Boolean parseToggle(String value) {
        if (value.equalsIgnoreCase("on") || value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("off") || value.equalsIgnoreCase("false")) return false;
        return null;
    }

    private String money(double amount) { return String.format(Locale.US, "%.2f", amount); }
    private boolean deny(CommandSender sender) { sender.sendMessage(ChatColor.RED + "У вас нет прав для этой команды."); return true; }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("admin") && !sender.hasPermission("townyjobs.admin")) return Collections.emptyList();
        if (args.length == 1 && sender.hasPermission("townyjobs.admin")) {
            return match(Arrays.asList("admin", "reload"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("admin") && sender.hasPermission("townyjobs.admin")) {
            return match(Arrays.asList("help", "list", "status", "roles", "role", "salary", "payroll", "builder", "quota", "preview", "runpayroll", "salarytest", "reload"), args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("admin")) return townNames(args[2]);
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && Arrays.asList("payroll", "builder").contains(args[1].toLowerCase(Locale.ROOT))) return match(Arrays.asList("on", "off"), args[3]);
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && Arrays.asList("salary", "role").contains(args[1].toLowerCase(Locale.ROOT))) {
            if (args[1].equalsIgnoreCase("salary")) return roleNames(args[3]);
            return residentNames(args[2], args[3]);
        }
        if (args.length == 5 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("role")) return roleNames(args[4]);
        if (args.length == 6 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("role")) return match(Arrays.asList("on", "off", "toggle"), args[5]);
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && Arrays.asList("runpayroll", "salarytest").contains(args[1].toLowerCase(Locale.ROOT))) {
            if (args[1].equalsIgnoreCase("salarytest")) return residentNames(args[2], args[3]);
            return match(Collections.singletonList("confirm"), args[3]);
        }
        if (args.length == 6 && args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("salarytest")) return match(Collections.singletonList("confirm"), args[5]);
        return Collections.emptyList();
    }

    private List<String> townNames(String prefix) {
        List<String> names = new ArrayList<>();
        for (Town town : manager.getTowns()) names.add(town.getName());
        return match(names, prefix);
    }

    private List<String> residentNames(String townName, String prefix) {
        Town town = manager.findTown(townName);
        if (town == null) return Collections.emptyList();
        List<String> names = new ArrayList<>();
        for (Resident resident : manager.getResidents(town)) names.add(resident.getName());
        return match(names, prefix);
    }

    private List<String> roleNames(String prefix) {
        List<String> ids = new ArrayList<>();
        for (JobRole role : manager.getRoles()) ids.add(role.id);
        return match(ids, prefix);
    }

    private List<String> match(List<String> values, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String value : values) if (value.toLowerCase(Locale.ROOT).startsWith(lower)) result.add(value);
        return result;
    }
}
