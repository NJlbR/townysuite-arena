package com.towny.politics.gui;

import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.towny.politics.TownyPoliticsPlugin;
import com.towny.politics.manager.PoliticsManager;
import com.towny.politics.manager.PoliticsManager.Candidate;
import com.towny.politics.manager.PoliticsManager.Government;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Menus for government choice, candidate presentations, and secret voting. */
public final class PoliticsMenu {
    private final TownyPoliticsPlugin plugin;
    private final PoliticsManager manager;
    private final NamespacedKey actionKey;
    private final NamespacedKey candidateKey;
    private final DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());

    public PoliticsMenu(TownyPoliticsPlugin plugin, PoliticsManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        this.actionKey = new NamespacedKey(plugin, "politics-action");
        this.candidateKey = new NamespacedKey(plugin, "candidate-uuid");
    }

    public void openCreate(Player player, String command) {
        PoliticsMenuHolder holder = new PoliticsMenuHolder(PoliticsMenuHolder.View.CREATE, null, 0, command);
        String creationTitle = ChatColor.translateAlternateColorCodes('&', plugin.getConfig().getString("creation-menu-title", "§8Выбор строя города"));
        Inventory inventory = Bukkit.createInventory(holder, 27, creationTitle);
        holder.setInventory(inventory);
        fill(inventory, Material.GRAY_STAINED_GLASS_PANE, " ");
        inventory.setItem(11, make(Material.GOLDEN_HELMET, "§6§lМонархия", Arrays.asList(
                "§7Стандартный строй Towny.", "§7Мэр назначает жителей на должности", "§7и управляет городом с правами Towny.", "", "§eНажмите, чтобы основать монархию."), "choose-monarchy", null));
        inventory.setItem(15, make(Material.EMERALD_BLOCK, "§a§lРеспублика", Arrays.asList(
                "§7Тайные выборы мэра каждые 14 реальных дней.", "§7Каждые выборы длятся 3 реальных дня.", "§7Кандидату нужно прожить в городе 14 дней", "§7и сохранить самопрезентацию.", "", "§eНажмите, чтобы основать республику."), "choose-republic", null));
        player.openInventory(inventory);
    }

    public void openTown(Player player, Town town, int page) {
        if (town == null) return;
        PoliticsMenuHolder holder = new PoliticsMenuHolder(PoliticsMenuHolder.View.TOWN, town.getUUID(), page, null);
        String title = ChatColor.translateAlternateColorCodes('&', plugin.getConfig().getString("politics-menu-title", "§8Политика города"));
        String fullTitle = title + " · " + town.getName();
        if (fullTitle.length() > 32) fullTitle = fullTitle.substring(0, 32);
        Inventory inventory = Bukkit.createInventory(holder, 54, fullTitle);
        holder.setInventory(inventory);
        fill(inventory, Material.BLACK_STAINED_GLASS_PANE, " ");

        boolean republic = manager.isRepublic(town);
        boolean election = manager.isElectionActive(town);
        boolean governmentVote = manager.isGovernmentVoteActive(town);
        List<Candidate> candidates = election ? manager.candidates(town) : manager.upcomingCandidates(town);
        int pageSize = Math.max(9, Math.min(45, plugin.getConfig().getInt("candidate-page-size", 45)));
        int pages = Math.max(1, (candidates.size() + pageSize - 1) / pageSize);
        int safePage = Math.max(0, Math.min(page, pages - 1));

        List<String> summary = new ArrayList<>();
        summary.add("§7Строй: " + (republic ? "§aРеспублика" : "§6Монархия"));
        Resident mayor = town.getMayor();
        summary.add("§7Действующий мэр: §f" + (mayor == null ? "не выбран" : mayor.getName()));
        if (governmentVote) {
            summary.add("§6РЕФЕРЕНДУМ О СМЕНЕ СТРОЯ ОТКРЫТ");
            summary.add("§7Предложение: §f" + manager.governmentVoteFrom(town) + " → " + manager.governmentVoteTo(town));
            summary.add("§7Окончание: §f" + dateFormat.format(Instant.ofEpochMilli(manager.governmentVoteEnd(town))));
            summary.add("§7Результаты голосования скрыты до завершения.");
        } else if (republic) {
            if (election) {
                summary.add("§eВыборы ОТКРЫТЫ");
                summary.add("§7Завершение: §f" + dateFormat.format(Instant.ofEpochMilli(manager.electionEnd(town))));
                summary.add("§7Голоса тайные. Текущий результат не показывается.");
            } else {
                long next = manager.nextElection(town);
                summary.add("§7Следующие выборы: §f" + (next <= 0 ? "не назначены" : dateFormat.format(Instant.ofEpochMilli(next))));
                summary.add("§7В бюллетень попадут сохранённые самопрезентации.");
            }
        } else {
            summary.add("§7Мэр управляет городом со стандартными правами Towny.");
            summary.add("§7Чтобы включить выборы, выберите §eРеспублику§7 при создании города.");
        }
        inventory.setItem(4, make(republic ? Material.EMERALD : Material.GOLD_INGOT,
                republic ? "§a§lРеспублика города " + town.getName() : "§6§lМонархия города " + town.getName(), summary, "info", null));

        int end = Math.min(candidates.size(), (safePage + 1) * pageSize);
        for (int index = safePage * pageSize; index < end; index++) {
            Candidate candidate = candidates.get(index);
            boolean selected = manager.hasVoted(town, player.getUniqueId());
            String action = election ? "vote" : "profile";
            List<String> lore = wrap(candidate.presentation, 30);
            lore.add("");
            if (election) {
                lore.add(selected ? "§eВы уже проголосовали тайно." : "§aНажмите, чтобы проголосовать тайно.");
                lore.add("§8Число голосов будет скрыто до завершения выборов.");
            } else {
                lore.add("§7Самопрезентация кандидата на следующие выборы.");
            }
            inventory.setItem(index - safePage * pageSize, head(candidate, lore, action));
        }
        if (candidates.isEmpty()) {
            inventory.setItem(22, make(Material.PAPER,
                    republic ? "§eПока нет самопрезентаций кандидатов" : "§7Выборы не проводятся",
                    republic ? Arrays.asList("§7Жители со стажем от двух недель могут", "§7сохранить самопрезентацию через книгу ниже.")
                            : Arrays.asList("§7В городе действует стандартная монархия Towny.", "§7Строй выбирается при основании города."), "none", null));
        }

        inventory.setItem(45, make(Material.ARROW, "§fПредыдущая страница", Arrays.asList("§7Страница " + (safePage + 1) + " / " + pages), "previous", null));
        if (governmentVote) {
            boolean voted = manager.hasVotedGovernment(town, player.getUniqueId());
            inventory.setItem(46, make(Material.CLOCK, "§6§lРеферендум о смене строя", Arrays.asList(
                    "§7" + manager.governmentVoteFrom(town) + " → " + manager.governmentVoteTo(town),
                    "§7Завершение: §f" + dateFormat.format(Instant.ofEpochMilli(manager.governmentVoteEnd(town))),
                    voted ? "§aВы уже проголосовали тайно." : "§eВыберите «за» или «против» ниже.",
                    "§8Результаты скрыты до конца голосования."), "government-vote-info", null));
            inventory.setItem(48, make(voted ? Material.GRAY_DYE : Material.LIME_DYE,
                    voted ? "§7Ваш голос принят" : "§a§lЗа смену строя", Arrays.asList("§7Поддержать переход к " + manager.governmentVoteTo(town), "§7Голос тайный и изменить его нельзя."), voted ? "government-vote-info" : "government-vote-yes", null));
            inventory.setItem(50, make(voted ? Material.GRAY_DYE : Material.RED_DYE,
                    voted ? "§7Ваш голос принят" : "§c§lПротив смены строя", Arrays.asList("§7Оставить " + manager.governmentVoteFrom(town), "§7Голос тайный и изменить его нельзя."), voted ? "government-vote-info" : "government-vote-no", null));
        } else {
            boolean isMayor = town.getMayor() != null && town.getMayor().getUUID().equals(player.getUniqueId());
            List<String> changeLore = isMayor
                    ? Arrays.asList("§7Инициировать может действующий глава города:", "§7монарх или активный президент.", "§7Откроется трёхдневное тайное голосование.", "§7Большинство «за» меняет строй.", "", "§eНажмите, чтобы начать.")
                    : Arrays.asList("§7Смену строя может инициировать", "§7только действующий монарх или президент.");
            inventory.setItem(46, make(isMayor ? Material.WRITABLE_BOOK : Material.BOOK,
                    isMayor ? "§e§lИнициировать смену строя" : "§7Смена политического строя", changeLore,
                    isMayor ? "government-change" : "government-change-info", null));
        }
        inventory.setItem(47, make(Material.COMPASS, "§bСтатус города", summary, "info", null));
        List<String> campaignLore = new ArrayList<>();
        campaignLore.add("§7Жители со стажем в городе не менее");
        campaignLore.add("§714 реальных дней могут создать или изменить презентацию.");
        campaignLore.add("§7Презентацию увидят избиратели вашего города.");
        inventory.setItem(49, make(Material.WRITABLE_BOOK, "§e§lСоздать / изменить самопрезентацию", campaignLore, "campaign", null));
        inventory.setItem(51, make(Material.NAME_TAG, "§fТайное голосование", Arrays.asList(
                election ? (manager.hasVoted(town, player.getUniqueId()) ? "§aВаш голос принят." : "§eВы ещё не голосовали.") : "§7Сейчас голосование закрыто.",
                "§7Число голосов за кандидатов скрыто до завершения выборов."), "vote-status", null));
        inventory.setItem(53, make(Material.ARROW, "§fСледующая страница", Arrays.asList("§7Страница " + (safePage + 1) + " / " + pages), "next", null));
        player.openInventory(inventory);
    }

    private ItemStack head(Candidate candidate, List<String> lore, String action) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta raw = item.getItemMeta();
        if (raw instanceof SkullMeta meta) {
            OfflinePlayer owner = Bukkit.getOfflinePlayer(candidate.uuid);
            meta.setOwningPlayer(owner);
            meta.setDisplayName("§f§l" + candidate.name);
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
            meta.getPersistentDataContainer().set(candidateKey, PersistentDataType.STRING, candidate.uuid.toString());
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack make(Material material, String name, List<String> lore, String action, UUID candidate) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            if (action != null) meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
            if (candidate != null) meta.getPersistentDataContainer().set(candidateKey, PersistentDataType.STRING, candidate.toString());
            item.setItemMeta(meta);
        }
        return item;
    }

    private void fill(Inventory inventory, Material material, String title) {
        ItemStack filler = new ItemStack(material);
        ItemMeta meta = filler.getItemMeta();
        if (meta != null) { meta.setDisplayName(title); filler.setItemMeta(meta); }
        for (int slot = 0; slot < inventory.getSize(); slot++) inventory.setItem(slot, filler.clone());
    }

    private List<String> wrap(String text, int width) {
        List<String> result = new ArrayList<>();
        String[] words = text.replace('\n', ' ').split("\\s+");
        StringBuilder line = new StringBuilder("§7");
        for (String word : words) {
            if (line.length() + word.length() > width + 2) {
                result.add(line.toString());
                line = new StringBuilder("§7");
            }
            if (line.length() > 2) line.append(' ');
            line.append(word);
        }
        if (line.length() > 2) result.add(line.toString());
        return result.stream().limit(9).collect(Collectors.toCollection(ArrayList::new));
    }

    public String action(ItemStack item) {
        if (item == null || item.getItemMeta() == null) return null;
        return item.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
    }

    public UUID candidate(ItemStack item) {
        if (item == null || item.getItemMeta() == null) return null;
        String raw = item.getItemMeta().getPersistentDataContainer().get(candidateKey, PersistentDataType.STRING);
        try { return raw == null ? null : UUID.fromString(raw); }
        catch (IllegalArgumentException ignored) { return null; }
    }
}
