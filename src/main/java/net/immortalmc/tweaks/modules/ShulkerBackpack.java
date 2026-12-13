package net.immortalmc.tweaks.modules;

import net.immortalmc.tweaks.immcTweaks;

import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;

import net.kyori.adventure.text.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Shulker Backpack module - opens shulker box inventory when right-clicked in inventory.
 * Changes to the preview sync immediately back to the shulker.
 *
 * Config: shulker-backpack.enabled (the on/off switch is handled in immcTweaks).
 */
public class ShulkerBackpack implements Listener {
    private static boolean isShulker(ItemStack item) {
        return item != null && Tag.SHULKER_BOXES.isTagged(item.getType());
    }

    // Maps players to the slot of their shulker box (the tagged slot).
    // This tracks which shulker each player has open in their backpack.
    private final Map<Player, Integer> activeShulkerSlots = new HashMap<>();

    // Maps players to their currently open preview inventory.
    // This tracks which shulker backpack preview each player has active.
    private final Map<Player, Inventory> openPreviews = new HashMap<>();

    private final immcTweaks plugin;

    public ShulkerBackpack(immcTweaks plugin) {
        this.plugin = plugin;
    }

    private void playShulkerSound(Player player, Sound sound) {
        // Vanilla uses volume 0.5 and a pitch between 0.9 and 1.0
        float pitch = 0.9f + ThreadLocalRandom.current().nextFloat() * 0.1f;
        player.getWorld().playSound(player.getLocation(), sound, SoundCategory.BLOCKS, 0.5f, pitch);
    }

    // Handles right-clicks in the player's inventory.
    // Opens the shulker backpack preview if the player right-clicks a shulker box.
    // Protects the tagged shulker from being moved or swapped while the preview is open.
    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        // While a preview is open, protect the shulker it came from
        Integer slot = activeShulkerSlots.get(player);
        if (slot != null) {
            boolean clickedTagged = event.getClickedInventory() == player.getInventory()
                    && event.getSlot() == slot;
            boolean swappedWithTagged =
                    (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() == slot)
                    || (event.getClick() == ClickType.SWAP_OFFHAND && slot == 40);

            if (clickedTagged || swappedWithTagged) {
                event.setCancelled(true);
                return;
            }
        }

        // Only handle right-clicks
        if (event.getAction() != InventoryAction.PICKUP_HALF) return;

        // Only the player's own inventory
        Inventory clickedInventory = event.getClickedInventory();
        if (clickedInventory == null || clickedInventory.getType() != InventoryType.PLAYER) return;

        // Only shulker boxes
        ItemStack clickedItem = event.getCurrentItem();
        if (!isShulker(clickedItem)) return;
        if (!(clickedItem.getItemMeta() instanceof BlockStateMeta)) return;

        // Never pick the shulker up with the cursor
        event.setCancelled(true);

        // One preview at a time
        if (openPreviews.containsKey(player)) return;

        int targetSlot = event.getSlot();
        Bukkit.getScheduler().runTask(plugin, () -> openPreview(player, targetSlot));
    }

    // Handles right-clicking in the air.
    // Opens the shulker backpack preview if the player right-clicks while holding a shulker box.
    // Prefers the main hand, but also checks the off-hand if the main hand doesn't have a shulker box.
    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR) return;

        EquipmentSlot hand = event.getHand();
        if (hand == null) return;

        Player player = event.getPlayer();
        PlayerInventory inventory = player.getInventory();

        int slot;
        if (hand == EquipmentSlot.HAND) {
            slot = inventory.getHeldItemSlot();
        } else {
            // Main hand has priority over off hand
            if (isShulker(inventory.getItemInMainHand())) return;
            slot = 40;
        }

        openPreview(player, slot);
    }

    // Opens the shulker backpack preview for the given slot.
    // Creates a preview inventory with the shulker's contents and registers it for event handling.
    private void openPreview(Player player, int slot) {
        // One preview at a time
        if (openPreviews.containsKey(player)) return;

        ItemStack item = player.getInventory().getItem(slot);
        if (!isShulker(item)) return;
        if (!(item.getItemMeta() instanceof BlockStateMeta bsm)) return;
        if (!(bsm.getBlockState() instanceof ShulkerBox box)) return;

        Component title = bsm.hasDisplayName() ? bsm.displayName() : Component.text("Shulker Box");

        Inventory preview = Bukkit.createInventory(null, InventoryType.SHULKER_BOX, title);
        preview.setContents(box.getInventory().getContents());

        // openInventory returns null if another plugin cancelled the open
        if (player.openInventory(preview) == null) return;

        // Register only once the preview is actually open
        openPreviews.put(player, preview);
        activeShulkerSlots.put(player, slot);

        playShulkerSound(player, Sound.BLOCK_SHULKER_BOX_OPEN);

        //plugin.getLogger().info("[ShulkerBackpack] Opened shulker for " + player.getName() + " from slot " + slot);
    }

    // Handles clicks on the preview inventory.
    // Syncs changes back to the shulker box immediately when interacting with either inventory.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClickPreview(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Inventory preview = openPreviews.get(player);
        if (preview == null) return;

        // Sync whenever interacting with preview or player inventory while preview is open
        if (event.getInventory() == preview) {
            Bukkit.getScheduler().runTask(plugin, () -> syncPreviewToShulker(player));
        }
    }

    // Handles drag operations on the preview inventory.
    // Syncs changes back to the shulker box immediately when dragging items.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Inventory preview = openPreviews.get(player);
        if (preview == null) return;

        // Sync when dragging items in preview or player inventory
        if (event.getInventory() == preview) {
            Bukkit.getScheduler().runTask(plugin, () -> syncPreviewToShulker(player));
        }
    }

    // Syncs the preview inventory contents back to the shulker box.
    // Only syncs if the preview is still open and the shulker box is still valid.
    private void syncPreviewToShulker(Player player) {
        // Only sync if the preview is still open 
        if (!openPreviews.containsKey(player) || !activeShulkerSlots.containsKey(player)) return;

        Inventory preview = openPreviews.get(player);
        Integer slot = activeShulkerSlots.get(player);
        if (preview == null || slot == null) return;

        ItemStack item = player.getInventory().getItem(slot);
        if (!isShulker(item)) return;
        if (!(item.getItemMeta() instanceof BlockStateMeta bsm)) return;
        if (!(bsm.getBlockState() instanceof ShulkerBox box)) return;

        // Copy preview contents back to shulker
        box.getInventory().setContents(preview.getContents());
        bsm.setBlockState(box);

        item.setItemMeta(bsm);
    }

    // Handles closing the shulker backpack preview.
    // Cleans up the maps.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;

        Inventory preview = openPreviews.get(player);
        if (preview == null || event.getInventory() != preview) return;

        syncPreviewToShulker(player); // final sync before cleanup

        openPreviews.remove(player);
        activeShulkerSlots.remove(player);

        playShulkerSound(player, Sound.BLOCK_SHULKER_BOX_CLOSE);
    }
}
