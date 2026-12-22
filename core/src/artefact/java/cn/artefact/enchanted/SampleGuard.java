package cn.artefact.enchanted;

import org.bukkit.block.Crafter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import com.destroystokyo.paper.event.inventory.PrepareResultEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Prevent vanilla workstations from transferring real enchants off a test fixture. */
final class SampleGuard implements Listener {
    private boolean marked(ItemStack item) {
        return item != null && !item.isEmpty() &&
                (SlotData.tagged(item.getPersistentDataContainer()) || BookCodec.marked(item.getPersistentDataContainer()) || Gear.protectedItem(item));
    }

    private boolean includesSample(Inventory inventory) {
        for (var item : inventory.getContents()) if (marked(item)) return true;
        return false;
    }

    static boolean protectedStation(InventoryType type) {
        return switch (type) {
            case ANVIL, GRINDSTONE, SMITHING, CRAFTING, WORKBENCH -> true;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepareEnchant(PrepareItemEnchantEvent event) {
        if (marked(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent event) {
        if (marked(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onStation(PrepareResultEvent event) {
        var top = event.getView().getTopInventory();
        if (protectedStation(top.getType()) && (marked(event.getResult()) || includesSample(top)))
            event.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCraft(PrepareItemCraftEvent event) {
        var grid = event.getInventory();
        if (includesSample(grid)) grid.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAutoCraft(CrafterCraftEvent event) {
        if (event.getBlock().getState(false) instanceof Crafter crafter && includesSample(crafter.getInventory()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTake(InventoryClickEvent event) {
        if (event.getSlotType() != InventoryType.SlotType.RESULT) return;
        var top = event.getView().getTopInventory();
        if (protectedStation(top.getType()) && (marked(event.getCurrentItem()) || includesSample(top)))
            event.setCancelled(true);
    }
}
