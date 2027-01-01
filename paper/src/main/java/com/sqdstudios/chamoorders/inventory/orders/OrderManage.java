package com.sqdstudios.chamoorders.inventory.orders;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.Messages;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.inventory.config.CustomSlotTypes;
import com.sqdstudios.chamoorders.orders.OrderManager;
import com.sqdstudios.sqdlib.paper.chamogui.config.GuiSlot;
import com.sqdstudios.sqdlib.paper.chamogui.listener.GuiListener;
import com.sqdstudios.sqdlib.paper.util.ColorUtil;
import com.sqdstudios.sqdlib.paper.util.ConfigUtil;
import com.sqdstudios.sqdlib.paper.util.SchedulerUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class OrderManage implements GuiListener.ChamoGui {

    private final ChamoOrdersPlugin plugin;
    private final Player player;
    private final UUID orderUuid;
    private final YourOrders parent;
    private final MainOrder mainOrder;
    private final OrderManager orderManager;

    private final YamlConfiguration config;
    private final List<GuiSlot> slots;
    private final Map<Integer, GuiSlot> slotMap = new HashMap<>();
    private final Inventory inventory;

    public OrderManage(ChamoOrdersPlugin plugin, Player player, Order order,
                       @Nullable YourOrders parent, @Nullable MainOrder mainOrder) {
        this.plugin = plugin;
        this.player = player;
        this.orderUuid = order.orderUuid();
        this.parent = parent;
        this.mainOrder = mainOrder;
        this.orderManager = plugin.getOrderManager();

        this.config = plugin.getUiConfig("ui/inv/manageorder.yml");
        this.slots = CustomSlotTypes.parseSlots(config.getConfigurationSection("slots"));
        this.inventory = Bukkit.createInventory(
                this,
                config.getInt("size", 27),
                ColorUtil.parse(player, config.getString("title", "<dark_gray>Manage Order"))
        );

        refresh();
    }

    public void refresh() {
        inventory.clear();
        slotMap.clear();

        Order current = orderManager.getOrder(orderUuid);
        Map<String, String> placeholders = new HashMap<>();
        if (current != null) {
            placeholders.put("pending", String.valueOf(current.pendingCollection()));
            placeholders.put("delivered", String.valueOf(current.delivered()));
            placeholders.put("amount", String.valueOf(current.amount()));
            placeholders.put("collected", String.valueOf(current.collected()));
            placeholders.put("remaining", String.valueOf(current.remaining()));
            placeholders.put("price", String.valueOf(current.pricePerItem()));
            placeholders.put("total", String.valueOf(current.totalPrice()));
            placeholders.put("refund", String.valueOf(current.remainingValue()));
            placeholders.put("buyer", current.owner().getName() == null ? "Unknown" : current.owner().getName());
        }

        for (GuiSlot slot : slots) {
            if (slot.slot() < 0 || slot.slot() >= inventory.getSize()) {
                continue;
            }
            slotMap.put(slot.slot(), slot);

            if (slot.type() instanceof CustomSlotTypes.OrderInfo) {
                if (current != null) {
                    inventory.setItem(slot.slot(), plugin.renderOrderItem(current));
                } else {
                    inventory.setItem(slot.slot(), barrier(Messages.raw(plugin, "orders.gui.order-not-found")));
                }
                continue;
            }

            inventory.setItem(slot.slot(), createStaticItem(slot, placeholders));
        }
    }

    public void open() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            refresh();
            player.openInventory(inventory);
        }, () -> {
        });
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null || !(event.getClickedInventory().getHolder() instanceof OrderManage)) {
            return;
        }

        GuiSlot def = slotMap.get(event.getRawSlot());
        if (def == null) {
            return;
        }

        switch (def.type()) {
            case CustomSlotTypes.CollectItems ignored -> collectItems();
            case CustomSlotTypes.CancelOrder ignored -> confirmCancel();
            case CustomSlotTypes.BackSlot ignored -> returnToParent();
            default -> {
            }
        }
    }

    private void collectItems() {
        Order current = orderManager.getOrder(orderUuid);
        if (current == null) {
            player.sendMessage(Messages.parse(plugin, player, "orders.not-found"));
            returnToParent();
            return;
        }

        OrderManager.CollectionResult result = orderManager.collect(orderUuid, player);
        if (!result.success()) {
            player.sendMessage(Messages.parseRaw(player, result.message()));
            refresh();
            return;
        }

        player.sendMessage(Messages.parse(plugin, player, result.message()));
        if (result.removed()) {
            player.sendMessage(Messages.parse(plugin, player, "orders.completed-removed"));
            returnToParent();
        } else {
            refresh();
        }
    }

    private void confirmCancel() {
        Order current = orderManager.getOrder(orderUuid);
        if (current == null) {
            player.sendMessage(Messages.parse(plugin, player, "orders.not-found"));
            returnToParent();
            return;
        }

        Component title = Messages.parse(plugin, player, "dialogs.cancel-order.title");
        List<Component> lines = List.of(
                Messages.parse(plugin, player, "dialogs.cancel-order.refund",
                        Map.of("refund", String.valueOf(current.remainingValue()))),
                Messages.parse(plugin, player, "dialogs.cancel-order.items-returned",
                        Map.of("items", String.valueOf(current.pendingCollection())))
        );

        ConfirmationDialog.open(plugin, title, lines, player, yes -> {
            player.closeDialog();
            if (!Boolean.TRUE.equals(yes)) {
                return;
            }
            SchedulerUtil.runForEntity(plugin, player, () -> {
                OrderManager.CancelResult result = orderManager.cancel(orderUuid, player);
                if (!result.success()) {
                    player.sendMessage(Messages.parseRaw(player, result.error()));
                    refresh();
                    return;
                }

                player.sendMessage(Messages.parse(plugin, player, "orders.cancelled", Map.of(
                        "refund", String.valueOf(result.refunded()),
                        "items", String.valueOf(result.itemsReturned())
                )));
                returnToParent();
            }, () -> {
            });
        });
    }

    private void returnToParent() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            player.closeInventory();
            if (parent != null) {
                parent.open();
            } else if (mainOrder != null) {
                mainOrder.open();
            }
        }, () -> {
        });
    }

    private ItemStack barrier(String name) {
        ItemStack item = ItemStack.of(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.customName(ColorUtil.parse(player, name));
            item.setItemMeta(meta);
        }
        return item;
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
