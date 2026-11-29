package com.towny.politics.listener;

import com.palmergames.bukkit.towny.object.Town;
import com.towny.politics.TownyPoliticsPlugin;
import com.towny.politics.gui.PoliticsMenu;
import com.towny.politics.gui.PoliticsMenuHolder;
import com.towny.politics.manager.PoliticsManager;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class PoliticsListener implements Listener {
    private final TownyPoliticsPlugin plugin;
    private final PoliticsManager manager;
    private final PoliticsMenu menu;
    private final Set<UUID> editingPresentation = new HashSet<>();

    public PoliticsListener(TownyPoliticsPlugin plugin, PoliticsManager manager, PoliticsMenu menu) {
        this.plugin = plugin;
        this.manager = manager;
        this.menu = menu;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof PoliticsMenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() == null
                || !event.getClickedInventory().equals(event.getView().getTopInventory())) return;
        ItemStack item = event.getCurrentItem();
        String action = menu.action(item);
        if (holder.getView() == PoliticsMenuHolder.View.CREATE) {
            if ("choose-monarchy".equals(action)) {
                plugin.chooseGovernmentAndCreate(player, PoliticsManager.Government.MONARCHY, holder.getCreationCommand());
            } else if ("choose-republic".equals(action)) {
                plugin.chooseGovernmentAndCreate(player, PoliticsManager.Government.REPUBLIC, holder.getCreationCommand());
            }
            return;
        }

        Town town = manager.findTown(holder.getTownId().toString());
        if (town == null || !town.hasResident(player.getUniqueId())) {
            player.closeInventory();
            player.sendMessage(ChatColor.RED + "Вы должны быть жителем этого города, чтобы открыть политическое меню.");
            return;
        }
        switch (action == null ? "" : action) {
            case "government-change" -> {
                var initiator = manager.findResident(player.getName());
                if (manager.initiateGovernmentChange(town, initiator)) {
                    player.sendMessage(ChatColor.GREEN + "Начато трёхдневное тайное голосование за смену строя.");
                } else {
                    player.sendMessage(ChatColor.RED + "Инициировать смену строя может только действующий глава города, и только когда другие политические голосования закрыты.");
                }
                menu.openTown(player, town, holder.getPage());
            }
            case "government-vote-yes", "government-vote-no" -> {
                boolean change = action.equals("government-vote-yes");
                if (manager.castGovernmentVote(player, town, change)) {
                    player.sendMessage(ChatColor.GREEN + "Ваш тайный голос принят. Результаты откроются после окончания референдума.");
                } else {
                    player.sendMessage(ChatColor.RED + "Голос не принят: референдум закрыт или вы уже голосовали.");
                }
                menu.openTown(player, town, holder.getPage());
            }
            case "government-vote-info" -> player.sendMessage(ChatColor.YELLOW + "Результаты референдума скрыты до завершения трёхдневного голосования.");
            case "government-change-info" -> player.sendMessage(ChatColor.YELLOW + "Инициировать смену строя может только действующий монарх или активный президент.");
            case "previous" -> menu.openTown(player, town, holder.getPage() - 1);
            case "next" -> menu.openTown(player, town, holder.getPage() + 1);
            case "campaign" -> beginPresentation(player, town);
            case "vote" -> {
                UUID candidate = menu.candidate(item);
                if (candidate == null || !manager.isElectionActive(town)) {
                    player.sendMessage(ChatColor.YELLOW + "Сейчас выборы не проводятся.");
                } else if (manager.hasVoted(town, player.getUniqueId())) {
                    player.sendMessage(ChatColor.YELLOW + "Вы уже отдали свой тайный голос.");
                } else if (manager.castSecretBallot(player, town, candidate)) {
                    player.sendMessage(ChatColor.GREEN + "Ваш тайный голос принят.");
                } else {
                    player.sendMessage(ChatColor.RED + "Не удалось принять голос. Проверьте членство в городе и статус выборов.");
                }
                menu.openTown(player, town, holder.getPage());
            }
            default -> { }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof PoliticsMenuHolder) event.setCancelled(true);
    }

    private void beginPresentation(Player player, Town town) {
        var resident = manager.findResident(player.getName());
        if (resident == null || !manager.isEligibleCandidate(town, resident)) {
            long eligibleAt = manager.residenceSince(town, resident) + 14L * 24L * 60L * 60L * 1000L;
            long remaining = Math.max(0L, eligibleAt - System.currentTimeMillis());
            player.sendMessage(ChatColor.RED + "Создать самопрезентацию можно после 14 реальных дней в городе (осталось примерно "
                    + Math.max(1L, remaining / 86_400_000L) + " дн.)");
            return;
        }
        editingPresentation.add(player.getUniqueId());
        player.closeInventory();
        player.sendMessage(ChatColor.GOLD + "Введите самопрезентацию в чат (не более "
                + plugin.getConfig().getInt("presentation-max-characters", 500) + " символов).");
        player.sendMessage(ChatColor.GRAY + "Она будет сохранена для следующих выборов. Напишите «отмена», чтобы ничего не менять.");
        String current = manager.presentation(town, player.getUniqueId());
        if (!current.isBlank()) player.sendMessage(ChatColor.GRAY + "Текущий текст: " + current);
    }

    @EventHandler
    public void onChat(AsyncPlayerChatEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (!editingPresentation.remove(uuid)) return;
        event.setCancelled(true);
        String text = event.getMessage().strip();
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) return;
            if (text.equalsIgnoreCase("отмена") || text.equalsIgnoreCase("cancel")) {
                player.sendMessage(ChatColor.YELLOW + "Редактирование отменено.");
                return;
            }
            Town town = manager.getPlayerTown(player);
            var resident = manager.findResident(player.getName());
            if (town == null || resident == null || !manager.setPresentation(town, resident, text)) {
                player.sendMessage(ChatColor.RED + "Не удалось сохранить текст. Нужно прожить в текущем городе 14 реальных дней и ввести непустую презентацию.");
                return;
            }
            player.sendMessage(ChatColor.GREEN + "Самопрезентация сохранена. Избиратели увидят её на следующих выборах.");
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { editingPresentation.remove(event.getPlayer().getUniqueId()); }
}
