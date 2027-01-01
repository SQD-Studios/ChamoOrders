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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DeliveryConfirm implements GuiListener.ChamoGui {

    private final ChamoOrdersPlugin plugin;
    private final Player player;
    private final Order order;
    private final List<ItemStack> acceptedItems;
    private final int acceptedAmount;
    private final MainOrder mainOrder;
    private final OrderManager orderManager;

    private final YamlConfiguration config;
    private final List<GuiSlot> slots;
    private final Map<Integer, GuiSlot> slotMap = new HashMap<>();
    private final Inventory inventory;

    private boolean actioned;

    public DeliveryConfirm(Player player, Order order, List<ItemStack> acceptedItems,
                           @Nullable MainOrder mainOrder, ChamoOrdersPlugin plugin) {
        this.plugin = plugin;
        this.player = player;
        this.order = order;
        this.acceptedItems = acceptedItems;
        this.acceptedAmount = InventoryUtil.totalAmount(acceptedItems);
        this.mainOrder = mainOrder;
        this.orderManager = plugin.getOrderManager();

        this.config = plugin.getUiConfig("ui/inv/deliver.yml");
        this.slots = CustomSlotTypes.parseSlots(config.getConfigurationSection("slots"));
        this.inventory = Bukkit.createInventory(
                this,
                config.getInt("size", 27),
                ColorUtil.parse(player, config.getString("title", "Confirm Delivery"))
        );

        refresh();
    }

    public void refresh() {
        inventory.clear();
        slotMap.clear();

        Order current = orderManager.getOrder(order.orderUuid());
        Order displayOrder = current == null ? order : current;

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("amount", String.valueOf(acceptedAmount));
        placeholders.put("price", String.valueOf(displayOrder.pricePerItem()));
        placeholders.put("total", String.valueOf(displayOrder.pricePerItem() * acceptedAmount));
        placeholders.put("remaining", String.valueOf(displayOrder.remaining()));
        placeholders.put("delivered", String.valueOf(displayOrder.delivered()));
        placeholders.put("order_amount", String.valueOf(displayOrder.amount()));

        for (GuiSlot slot : slots) {
            if (slot.slot() < 0 || slot.slot() >= inventory.getSize()) {
                continue;
            }
            slotMap.put(slot.slot(), slot);
            if (slot.type() instanceof CustomSlotTypes.OrderInfo) {
                inventory.setItem(slot.slot(), plugin.renderOrderItem(displayOrder));
            } else {
                inventory.setItem(slot.slot(), createStaticItem(slot, placeholders));
            }
        }

        if (current == null) {
            // Order disappeared between opening the input screen and the confirmation screen.
            // The caller will receive their items when this GUI closes.
            for (GuiSlot slot : slots) {
                if (slot.type() instanceof CustomSlotTypes.ConfirmDelivery) {
                    inventory.setItem(slot.slot(), ItemStack.of(Material.BARRIER));
                }
            }
        }
    }

    public void open() {
        SchedulerUtil.runForEntity(plugin, player, () -> player.openInventory(inventory), () -> {
        });
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null || !(event.getClickedInventory().getHolder() instanceof DeliveryConfirm)) {
            return;
        }

        GuiSlot def = slotMap.get(event.getRawSlot());
        if (def == null) {
            return;
        }

        switch (def.type()) {
            case CustomSlotTypes.ConfirmDelivery ignored -> confirmDelivery();
            case CustomSlotTypes.CancelDelivery ignored -> cancelDelivery();
            case CustomSlotTypes.BackSlot ignored -> cancelDelivery();
            default -> {
            }
        }
    }

    private void confirmDelivery() {
        if (actioned) {
            return;
        }
        actioned = true;

        OrderManager.DeliveryResult result = orderManager.deliver(order.orderUuid(), acceptedItems, player);
        if (!result.success()) {
            InventoryUtil.giveOrDrop(player, acceptedItems);
            player.sendMessage(Messages.parseRaw(player, result.error()));
        } else {
            int excess = acceptedAmount - result.delivered();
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

        closeAndReturn();
    }

    private void cancelDelivery() {
        if (actioned) {
            return;
        }
        actioned = true;

        InventoryUtil.giveOrDrop(player, acceptedItems);
        player.sendMessage(Messages.parse(plugin, player, "orders.delivery-cancelled"));
        closeAndReturn();
    }

    private void closeAndReturn() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            player.closeInventory();
            if (mainOrder != null) {
                mainOrder.open();
            }
        }, () -> {
        });
    }

    @Override
    public void handleClose(InventoryCloseEvent event) {
        if (actioned) {
            return;
        }
        actioned = true;
        InventoryUtil.giveOrDrop(player, acceptedItems);
        player.sendMessage(Messages.parse(plugin, player, "orders.delivery-cancelled"));
        if (mainOrder != null) {
            SchedulerUtil.runForEntity(plugin, player, mainOrder::open, () -> {
            });
        }
    }

    private @NotNull ItemStack createStaticItem(@NotNull GuiSlot def, @NotNull Map<String, String> placeholders) {
        Material material = def.material() == null ? Material.BARRIER : def.material();
        ItemStack item = ItemStack.of(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.customName(ColorUtil.parse(player, def.name(), placeholders));
            meta.lore(def.lore().stream()
                    .map(line -> ColorUtil.parse(player, line, placeholders))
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
