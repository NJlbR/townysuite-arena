package com.towny.politics.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

public final class PoliticsMenuHolder implements InventoryHolder {
    public enum View { CREATE, TOWN }

    private final View view;
    private final UUID townId;
    private final int page;
    private final String creationCommand;
    private Inventory inventory;

    public PoliticsMenuHolder(View view, UUID townId, int page, String creationCommand) {
        this.view = view;
        this.townId = townId;
        this.page = page;
        this.creationCommand = creationCommand;
    }

    public View getView() { return view; }
    public UUID getTownId() { return townId; }
    public int getPage() { return page; }
    public String getCreationCommand() { return creationCommand; }
    public void setInventory(Inventory inventory) { this.inventory = inventory; }

    @Override
    public Inventory getInventory() { return inventory; }
}
