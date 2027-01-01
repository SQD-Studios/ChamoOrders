package com.sqdstudios.chamoorders.inventory.orders;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.Messages;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.inventory.config.CustomSlotTypes;
import com.sqdstudios.chamoorders.orders.InventoryUtil;
import com.sqdstudios.chamoorders.orders.OrderManager;
import com.sqdstudios.sqdlib.paper.chamogui.config.GuiSlot;
import com.sqdstudios.sqdlib.paper.chamogui.listener.GuiListener;
import com.sqdstudios.sqdlib.paper.util.ColorUtil;
import com.sqdstudios.sqdlib.paper.util.ConfigUtil;
import com.sqdstudios.sqdlib.paper.util.SchedulerUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class OrderSellItems implements GuiListener.ChamoGuiManual {

    private final YamlConfiguration config;
    private final List<GuiSlot> slots;
    private final Map<Integer, GuiSlot> slotsMap = new HashMap<>();
    private final Set<Integer> pluginSlots = new HashSet<>();

    private final Inventory inventory;
    private final Order order;
    private final Player player;
    private final ChamoOrdersPlugin plugin;
    private final MainOrder mainOrder;
    private final OrderManager orderManager;

    private boolean processingClose;

    public OrderSellItems(Player player, Order order, @Nullable MainOrder mainOrder, ChamoOrdersPlugin plugin) {
        this.config = plugin.getUiConfig("ui/inv/sellorders.yml");
        this.slots = CustomSlotTypes.parseSlots(config.getConfigurationSection("slots"));
        this.player = player;
        this.order = order;
        this.plugin = plugin;
        this.mainOrder = mainOrder;
        this.orderManager = plugin.getOrderManager();

        this.inventory = Bukkit.createInventory(
                this,
                config.getInt("size", 27),
                ColorUtil.parse(player, config.getString("title", "Put the items you want to deliver"))
        );

        refresh();
    }

    public void refresh() {
        inventory.clear();
        slotsMap.clear();
        pluginSlots.clear();

        for (GuiSlot slot : slots) {
            if (slot.slot() < 0 || slot.slot() >= inventory.getSize()) {
                continue;
            }
            pluginSlots.add(slot.slot());
            slotsMap.put(slot.slot(), slot);
            inventory.setItem(slot.slot(), createStaticItem(slot));
        }
    }

    public void open() {
        SchedulerUtil.runForEntity(plugin, player, () -> player.openInventory(inventory), () -> {
        });
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null) {
            return;
        }

        int slot = event.getRawSlot();
        if (event.getClickedInventory().getHolder() instanceof OrderSellItems) {
            GuiSlot def = slotsMap.get(slot);
            if (def != null) {
                event.setCancelled(true);
                if (def.type() instanceof CustomSlotTypes.DeliverItems
                        || def.type() instanceof CustomSlotTypes.OpenDeliverUi) {
                    processClose();
                }
                return;
            }

            if (event.isShiftClick() && !pluginSlots.isEmpty()) {
                event.setCancelled(true);
            }
            return;
        }

        // Clicked in the player's own inventory. Shift-clicking into a GUI with
        // configured plugin slots could put items into those slots, so block it.
        if (event.isShiftClick() && !pluginSlots.isEmpty()) {
            event.setCancelled(true);
        }
    }

    @Override
    public void handleClose(InventoryCloseEvent event) {
        processClose();
    }

    private void processClose() {
        if (processingClose) {
            return;
        }
        processingClose = true;

        List<ItemStack> placedItems = extractPlacedItems();
        if (placedItems.isEmpty()) {
            reopenMain();
            return;
        }

        Order current = orderManager.getOrder(order.orderUuid());
        if (current == null || current.remaining() <= 0) {
            InventoryUtil.giveOrDrop(player, placedItems);
            player.sendMessage(Messages.parse(plugin, player, "orders.already-filled"));
            reopenMain();
            return;
        }

        InventoryUtil.ExtractionResult extraction = InventoryUtil.extractForOrder(
                placedItems,
                current.orderItem(),
                current.remaining()
        );
        List<ItemStack> acceptedItems = extraction.accepted();
        List<ItemStack> returnedItems = extraction.returned();
        int acceptedTotal = InventoryUtil.totalAmount(acceptedItems);

        InventoryUtil.giveOrDrop(player, returnedItems);

        if (acceptedTotal <= 0) {
            player.sendMessage(Messages.parse(plugin, player, "orders.none-matched-placed"));
            reopenMain();
            return;
        }

        String mode = config.getString("on-close", "OpenDeliverUi")
                .toUpperCase()
                .replace("_", "")
                .replace("-", "");

        if (mode.equals("DELIVERITEMS")) {
            deliverDirectly(current, acceptedItems, acceptedTotal);
            return;
        }

        SchedulerUtil.runForEntity(plugin, player,
                () -> new DeliveryConfirm(player, current, acceptedItems, mainOrder, plugin).open(),
                () -> InventoryUtil.giveOrDrop(player, acceptedItems)
        );
    }

    private List<ItemStack> extractPlacedItems() {
        List<ItemStack> placed = new ArrayList<>();
        for (int i = 0; i < inventory.getSize(); i++) {
            if (pluginSlots.contains(i)) {
                continue;
            }
            ItemStack item = inventory.getItem(i);
            if (item != null && item.getType() != Material.AIR) {
                placed.add(item.clone());
                inventory.setItem(i, null);
            }
        }
        return placed;
    }

    private void deliverDirectly(Order current, List<ItemStack> acceptedItems, int acceptedTotal) {
        OrderManager.DeliveryResult result = orderManager.deliver(current.orderUuid(), acceptedItems, player);
        if (!result.success()) {
            InventoryUtil.giveOrDrop(player, acceptedItems);
            player.sendMessage(Messages.parseRaw(player, result.error()));
        } else {
            int excess = acceptedTotal - result.delivered();
            if (excess > 0) {
                InventoryUtil.giveOrDrop(player, InventoryUtil.excessItems(acceptedItems, result.delivered()));
            }
            player.sendMessage(Messages.parse(plugin, player, "orders.delivered", Map.of(
                    "amount", String.valueOf(result.delivered()),
                    "payout", String.valueOf(result.payout())
            )));
            if (result.completed()) {
                player.sendMessage(Messages.parse(plugin, player, "orders.filled"));
            }
        }
        reopenMain();
    }

    private void reopenMain() {
        if (mainOrder == null) {
            return;
        }
        SchedulerUtil.runForEntity(plugin, player, mainOrder::open, () -> {
        });
    }

    private @NotNull ItemStack createStaticItem(@NotNull GuiSlot def) {
        Material material = def.material() == null ? Material.BARRIER : def.material();
        ItemStack item = ItemStack.of(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.customName(ColorUtil.parse(player, def.name(), Map.of()));
            meta.lore(def.lore().stream()
                    .map(line -> ColorUtil.parse(player, line, Map.of()))
                    .toList());
            meta.setEnchantmentGlintOverride(def.glow());
            item.setItemMeta(meta);
        }
        return item;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
