package com.sqdstudios.chamoorders.inventory.orders;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.Messages;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.inventory.config.CustomSlotTypes;
import com.sqdstudios.chamoorders.orders.OrderManager;
import com.sqdstudios.sqdlib.paper.chamogui.GuiFillerUtil;
import com.sqdstudios.sqdlib.paper.chamogui.GuiPaginationUtil;
import com.sqdstudios.sqdlib.paper.chamogui.config.GuiSlot;
import com.sqdstudios.sqdlib.paper.chamogui.config.SlotType;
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

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AdminOrders implements GuiListener.ChamoGui {

    private final ChamoOrdersPlugin plugin;
    private final Player player;
    private final OrderManager orderManager;
    private final YamlConfiguration config;
    private final List<GuiSlot> slots;
    private final GuiPaginationUtil<Order> pagination;
    private final Map<Integer, Order> orderMap = new HashMap<>();
    private final Map<Integer, GuiSlot> slotMap = new HashMap<>();

    private Inventory inventory;
    private int page = 1;

    public AdminOrders(ChamoOrdersPlugin plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
        this.orderManager = plugin.getOrderManager();
        this.config = plugin.getUiConfig("ui/inv/admin.yml");
        this.slots = CustomSlotTypes.parseSlots(config.getConfigurationSection("slots"));

        this.inventory = createInventory();

        Set<Integer> reserved = new HashSet<>();
        for (GuiSlot def : slots) {
            if (!(def.type() instanceof CustomSlotTypes.OrderItemSlot)) {
                reserved.add(def.slot());
            }
        }
        this.pagination = new GuiPaginationUtil<>(inventory.getSize(), this::isBorderSlot, reserved);

        refresh();

        orderManager.whenLoaded().thenRun(() -> SchedulerUtil.runForEntity(plugin, player, () -> {
            loadItems(true);
            refresh();
        }, () -> {
        }));
    }

    private Inventory createInventory() {
        return Bukkit.createInventory(
                this,
                config.getInt("size", 54),
                ColorUtil.parse(player, config.getString("title", "Admin Orders (Page %page%)"), Map.of("page", page))
        );
    }

    private void loadItems(boolean resetPage) {
        List<Order> orders = orderManager.getAllOrders().stream()
                .sorted(Comparator.comparing(Order::isFulfilled).thenComparing(Order::orderUuid))
                .toList();
        pagination.setItems(orders);

        if (!resetPage && page > 1) {
            int targetPage = Math.min(page, Math.max(1, pagination.getTotalPages()));
            for (int i = 1; i < targetPage; i++) {
                pagination.nextPage();
            }
            page = targetPage;
        } else {
            page = 1;
        }
    }

    public void open() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            loadItems(false);
            refresh();
            player.openInventory(inventory);
        }, () -> {
        });
    }

    public void refresh() {
        inventory.clear();
        orderMap.clear();
        slotMap.clear();

        GuiFillerUtil.apply(plugin, inventory, player);

        List<Order> pageOrders = pagination.getCurrentPageItems();
        List<Integer> available = pagination.getAvailableSlots();
        int index = 0;
        for (Order order : pageOrders) {
            if (index >= available.size()) {
                break;
            }
            int slot = available.get(index++);
            orderMap.put(slot, order);
            inventory.setItem(slot, plugin.renderOrderItem(order));
        }

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("total", String.valueOf(orderManager.countAllOrders()));
        placeholders.put("active", String.valueOf(orderManager.countActiveOrders()));
        placeholders.put("page", String.valueOf(page));

        for (GuiSlot def : slots) {
            if (def.slot() < 0 || def.slot() >= inventory.getSize()) {
                continue;
            }
            switch (def.type()) {
                case SlotType.NextPage ignored -> {
                    if (pagination.hasNext()) {
                        inventory.setItem(def.slot(), createStaticItem(def, placeholders));
                    }
                }
                case SlotType.PreviousPage ignored -> {
                    if (pagination.hasPrev()) {
                        inventory.setItem(def.slot(), createStaticItem(def, placeholders));
                    }
                }
                default -> inventory.setItem(def.slot(), createStaticItem(def, placeholders));
            }
            slotMap.put(def.slot(), def);
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null || !(event.getClickedInventory().getHolder() instanceof AdminOrders)) {
            return;
        }

        int slot = event.getRawSlot();
        Order order = orderMap.get(slot);
        if (order != null) {
            confirmCancel(order);
            return;
        }

        GuiSlot def = slotMap.get(slot);
        if (def == null) {
            return;
        }

        switch (def.type()) {
            case SlotType.NextPage ignored -> {
                if (pagination.hasNext()) {
                    pagination.nextPage();
                    page++;
                    SchedulerUtil.runForEntity(plugin, player, () -> {
                        inventory = createInventory();
                        refresh();
                        player.openInventory(inventory);
                    }, () -> {
                    });
                }
            }
            case SlotType.PreviousPage ignored -> {
                if (pagination.hasPrev()) {
                    pagination.prevPage();
                    page = Math.max(1, page - 1);
                    SchedulerUtil.runForEntity(plugin, player, () -> {
                        inventory = createInventory();
                        refresh();
                        player.openInventory(inventory);
                    }, () -> {
                    });
                }
            }
            default -> {
            }
        }
    }

    private void confirmCancel(Order order) {
        Order current = orderManager.getOrder(order.orderUuid());
        if (current == null) {
            player.sendMessage(Messages.parse(plugin, player, "orders.admin-not-found"));
            return;
        }

        String buyerName = current.owner().getName() == null ? "Unknown" : current.owner().getName();
        Component title = Messages.parse(plugin, player, "dialogs.admin-cancel.title");
        List<Component> lines = List.of(
                Messages.parse(plugin, player, "dialogs.admin-cancel.buyer", Map.of("buyer", buyerName)),
                Messages.parse(plugin, player, "dialogs.admin-cancel.refund",
                        Map.of("refund", String.valueOf(current.remainingValue()))),
                Messages.parse(plugin, player, "dialogs.admin-cancel.uncollected",
                        Map.of("items", String.valueOf(current.pendingCollection())))
        );

        ConfirmationDialog.open(plugin, title, lines, player, yes -> {
            player.closeDialog();
            if (!Boolean.TRUE.equals(yes)) {
                return;
            }
            SchedulerUtil.runForEntity(plugin, player, () -> {
                OrderManager.CancelResult result = orderManager.adminCancel(current.orderUuid());
                if (!result.success()) {
                    player.sendMessage(Messages.parseRaw(player, result.error()));
                    return;
                }

                player.sendMessage(Messages.parse(plugin, player, "orders.admin-cancelled",
                        Map.of("refund", String.valueOf(result.refunded()))));
                loadItems(false);
                refresh();
                player.openInventory(inventory);
            }, () -> {
            });
        });
    }

    private boolean isBorderSlot(int slot) {
        int row = slot / 9;
        int col = slot % 9;
        int totalRows = inventory.getSize() / 9;
        return row == 0 || row == totalRows - 1 || col == 0 || col == 8;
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
