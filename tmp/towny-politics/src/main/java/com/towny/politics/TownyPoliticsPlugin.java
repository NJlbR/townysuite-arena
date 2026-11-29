package com.towny.politics;

import com.palmergames.bukkit.towny.TownyCommandAddonAPI;
import com.palmergames.bukkit.towny.TownyCommandAddonAPI.CommandType;
import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.event.NewTownEvent;
import com.palmergames.bukkit.towny.event.PreNewTownEvent;
import com.palmergames.bukkit.towny.event.TownAddResidentEvent;
import com.palmergames.bukkit.towny.event.TownRemoveResidentEvent;
import com.palmergames.bukkit.towny.event.town.TownMayorChangeEvent;
import com.palmergames.bukkit.towny.object.Town;
import com.towny.politics.command.PoliticsCommand;
import com.towny.politics.gui.PoliticsMenu;
import com.towny.politics.manager.PoliticsManager;
import com.towny.politics.manager.PoliticsManager.Government;
import com.towny.politics.listener.PoliticsListener;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class TownyPoliticsPlugin extends JavaPlugin implements Listener {
    private PoliticsManager manager;
    private PoliticsMenu menu;
    private boolean townSubcommandRegistered;
    private final Map<UUID, String> interceptedCreateCommands = new HashMap<>();
    private final Map<UUID, Government> chosenCreationGovernment = new HashMap<>();
    private final Map<UUID, Government> activeCreation = new HashMap<>();
    private final Set<UUID> authorizedCreateDispatch = new HashSet<>();
    private UUID activeTownCreator;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new PoliticsManager(this);
        manager.load();
        manager.initializeTowns(manager.towns());
        menu = new PoliticsMenu(this, manager);
        PoliticsCommand command = new PoliticsCommand(this, manager, menu);
        if (getCommand("townypolitics") != null) {
            getCommand("townypolitics").setExecutor(command);
            getCommand("townypolitics").setTabCompleter(command);
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(new PoliticsListener(this, manager, menu), this);
        try {
            townSubcommandRegistered = TownyCommandAddonAPI.addSubCommand(CommandType.TOWN, "politics", command);
            if (!townSubcommandRegistered) getLogger().warning("Couldn't register /t politics. Use /townypolitics instead.");
        } catch (Throwable error) {
            getLogger().warning("Couldn't register /t politics; use /townypolitics instead: " + error.getMessage());
        }
        Bukkit.getScheduler().runTaskTimer(this, manager::tick, 20L, 20L * 30L);
        getLogger().info("TownyPolitics enabled: monarchy, republic, elections, secret ballots, and campaign profiles.");
    }

    @Override
    public void onDisable() {
        if (manager != null) manager.shutdown();
        if (townSubcommandRegistered) {
            try { TownyCommandAddonAPI.removeSubCommand(CommandType.TOWN, "politics"); }
            catch (Throwable ignored) { }
        }
        interceptedCreateCommands.clear();
        chosenCreationGovernment.clear();
        activeCreation.clear();
        authorizedCreateDispatch.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interceptNativeTownCreation(PlayerCommandPreprocessEvent event) {
        String message = event.getMessage();
        if (!isTownCreationCommand(message)) return;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (authorizedCreateDispatch.remove(id)) {
            Government government = chosenCreationGovernment.get(id);
            if (government != null) {
                activeCreation.put(id, government);
                activeTownCreator = id;
            }
            return;
        }
        event.setCancelled(true);
        interceptedCreateCommands.put(id, message);
        menu.openCreate(player, message);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void requireGovernmentChoice(PreNewTownEvent event) {
        Player creator = event.getPlayer();
        if (creator == null || !activeCreation.containsKey(creator.getUniqueId())) {
            event.setCancelled(true);
            if (creator != null) creator.sendMessage(ChatColor.RED + "Выберите политический строй города в меню перед созданием через /t new.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void townCreated(NewTownEvent event) {
        Town town = event.getTown();
        UUID creatorId = activeTownCreator;
        if (creatorId == null && town.getMayor() != null && activeCreation.containsKey(town.getMayor().getUUID())) {
            creatorId = town.getMayor().getUUID();
        }
        Government government = creatorId == null ? null : activeCreation.get(creatorId);
        // PreNewTownEvent prevents Towny from creating a town unless this choice exists.
        if (government == null) government = Government.MONARCHY;
        manager.registerCreatedTown(town, government);
        if (creatorId != null) {
            activeCreation.remove(creatorId);
            activeTownCreator = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void residentJoined(TownAddResidentEvent event) {
        manager.onResidentAdded(event.getTown(), event.getResident());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void residentLeft(TownRemoveResidentEvent event) {
        manager.onResidentRemoved(event.getTown(), event.getResident());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void townDeleted(DeleteTownEvent event) {
        Town town = null;
        try { town = manager.findTown(event.getTownName()); } catch (Throwable ignored) { }
        if (town != null) manager.deleteTown(town);
        else manager.deleteTownById(event.getTownUUID());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectRepublicTerm(TownMayorChangeEvent event) {
        Town town = event.getTown();
        if (town != null && manager.isRepublic(town) && !manager.mayChangeMayor(town)) {
            event.setCancelled(true);
            if (event.getCommandSender() != null) event.getCommandSender().sendMessage(ChatColor.RED + "В республике мэр избирается жителями и остаётся на срок до следующих выборов.");
        }
    }

    private boolean isTownCreationCommand(String message) {
        if (message == null) return false;
        String[] parts = message.trim().toLowerCase().split("\\s+");
        if (parts.length < 2) return false;
        String label = parts[0].replaceFirst("^/", "");
        int colon = label.lastIndexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        return (label.equals("t") || label.equals("town")) && parts[1].equals("new");
    }

    public void chooseGovernmentAndCreate(Player player, Government government, String command) {
        player.closeInventory();
        UUID id = player.getUniqueId();
        chosenCreationGovernment.put(id, government);
        interceptedCreateCommands.put(id, command);
        activeCreation.put(id, government);
        activeTownCreator = id;
        authorizedCreateDispatch.add(id);
        String raw = command.startsWith("/") ? command.substring(1) : command;
        Bukkit.getScheduler().runTask(this, () -> {
            try { player.performCommand(raw); }
            finally {
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    authorizedCreateDispatch.remove(id);
                    activeCreation.remove(id);
                    if (id.equals(activeTownCreator)) activeTownCreator = null;
                    chosenCreationGovernment.remove(id);
                    interceptedCreateCommands.remove(id);
                }, 2L);
            }
        });
    }

    public String pendingCreateCommand(Player player) { return interceptedCreateCommands.get(player.getUniqueId()); }
    public PoliticsManager getManager() { return manager; }
    public PoliticsMenu getMenu() { return menu; }
}
