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
import com.sqdstudios.sqdlib.paper.dialog.SimpleDialog;
import com.sqdstudios.sqdlib.paper.util.ColorUtil;
import com.sqdstudios.sqdlib.paper.util.ConfigUtil;
import com.sqdstudios.sqdlib.paper.util.SchedulerUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainOrder implements GuiListener.ChamoGui {

    private final YamlConfiguration ordersConfig;
    private final OrderManager orderManager;

    private final List<GuiSlot> slots;
    private final Set<Integer> orderSlots;
    private final GuiPaginationUtil<Order> pagination;
    private final Map<Integer, Order> orderMap = new HashMap<>();
    private final Map<Integer, GuiSlot> slotMap = new HashMap<>();

    private final YamlConfiguration searchDialog;
    private final Player player;
    private final ChamoOrdersPlugin plugin;

    private Inventory inventory;
    private String search;
    private int page = 1;
    private SortMode sortMode = SortMode.PRICE_PER_ITEM;

    public MainOrder(Player player, ChamoOrdersPlugin plugin) {
        this.ordersConfig = plugin.getUiConfig("ui/inv/orders.yml");
        this.orderManager = plugin.getOrderManager();
        this.player = player;
        this.plugin = plugin;
        this.slots = CustomSlotTypes.parseSlots(ordersConfig.getConfigurationSection("slots"));
        this.searchDialog = plugin.getUiConfig("ui/dialog/search-dialog.yml");

        this.inventory = createInventory();

        Set<Integer> buttonSlots = new HashSet<>();
        for (GuiSlot def : slots) {
            if (!(def.type() instanceof CustomSlotTypes.OrderItemSlot)) {
                buttonSlots.add(def.slot());
            }
        }

        Set<Integer> orderSlotSet = parseOrderPlaces();
        if (orderSlotSet == null) {
            orderSlotSet = new HashSet<>();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                if (!isBorderSlot(slot)) {
                    orderSlotSet.add(slot);
                }
            }
        }
        orderSlotSet.removeAll(buttonSlots);
        this.orderSlots = orderSlotSet;

        this.pagination = new GuiPaginationUtil<>(
                inventory.getSize(),
                slot -> !orderSlots.contains(slot),
                Set.of()
        );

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
                ordersConfig.getInt("size", 54),
                ColorUtil.parse(
                        player,
                        ordersConfig.getString("title", "Orders (Page %page%)"),
                        Map.of("page", page)
                )
        );
    }

    private void loadItems(boolean resetPage) {
        List<Order> activeOrders = orderManager.getActiveOrders().stream()
                .filter(this::matchesSearchFilter)
                .sorted(sortMode.comparator())
                .toList();

        pagination.setItems(activeOrders);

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
            inventory.setItem(slot, createOrderItem(order));
        }

        for (GuiSlot def : slots) {
            if (def.slot() < 0 || def.slot() >= inventory.getSize()) {
                continue;
            }

            switch (def.type()) {
                case CustomSlotTypes.SearchSlot ignored -> inventory.setItem(def.slot(), createSearchItem(def));
                case CustomSlotTypes.FilterSlot ignored -> inventory.setItem(def.slot(), createFilterItem(def));
                case SlotType.NextPage ignored -> {
                    if (pagination.hasNext()) {
                        inventory.setItem(def.slot(), createStaticItem(def, Map.of()));
                    }
                }
                case SlotType.PreviousPage ignored -> {
                    if (pagination.hasPrev()) {
                        inventory.setItem(def.slot(), createStaticItem(def, Map.of()));
                    }
                }
                default -> inventory.setItem(def.slot(), createStaticItem(def, Map.of()));
            }
            slotMap.put(def.slot(), def);
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null || !(event.getClickedInventory().getHolder() instanceof MainOrder)) {
            return;
        }

        int slot = event.getRawSlot();

        Order order = orderMap.get(slot);
        if (order != null) {
            openDelivery(order);
            return;
        }

        GuiSlot def = slotMap.get(slot);
        if (def == null) {
            return;
        }

        switch (def.type()) {
            case CustomSlotTypes.SearchSlot ignored -> {
                if (search != null && !search.isBlank()) {
                    search = null;
                    SchedulerUtil.runForEntity(plugin, player, () -> {
                        loadItems(true);
                        inventory = createInventory();
                        refresh();
                        player.openInventory(inventory);
                    }, () -> {
                    });
                } else {
                    openSearchDialog();
                }
            }
            case CustomSlotTypes.FilterSlot ignored -> {
                sortMode = sortMode.next();
                SchedulerUtil.runForEntity(plugin, player, () -> {
                    loadItems(true);
                    inventory = createInventory();
                    refresh();
                    player.openInventory(inventory);
                }, () -> {
                });
            }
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
            case CustomSlotTypes.OpenYourOrderGui ignored ->
                    new YourOrders(plugin, player, this).open();
            default -> {
            }
        }
    }

    private void openSearchDialog() {
        Component title = ColorUtil.parse(player, searchDialog.getString("title", "Search:"));
        Component content = ColorUtil.parse(player, searchDialog.getString("content", "Search"));

        SimpleDialog.getInput(title, player, "selectionsearch", content, search, input -> {
            if (input == null) {
                return;
            }
            player.closeDialog();
            SchedulerUtil.runForEntity(plugin, player, () -> {
                search = input.isBlank() ? null : input.trim();
                loadItems(true);
                inventory = createInventory();
                refresh();
                player.openInventory(inventory);
            }, () -> {
            });
        });
    }

    private void openDelivery(Order order) {
        Order current = orderManager.getOrder(order.orderUuid());
        if (current == null || current.remaining() <= 0) {
            player.sendMessage(Messages.parse(plugin, player, "orders.already-filled"));
            SchedulerUtil.runForEntity(plugin, player, () -> {
                loadItems(false);
                refresh();
            }, () -> {
            });
            return;
        }

        if (current.owner().getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(Messages.parse(plugin, player, "orders.cannot-deliver-own"));
            return;
        }

        new OrderSellItems(player, current, this, plugin).open();
    }

    public void open() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            loadItems(false);
            refresh();
            player.openInventory(inventory);
        }, () -> {
        });
    }

    public void open(@Nullable String search) {
        this.search = search == null || search.isBlank() ? null : search.trim();
        SchedulerUtil.runForEntity(plugin, player, () -> {
            loadItems(true);
            inventory = createInventory();
            refresh();
            player.openInventory(inventory);
        }, () -> {
        });
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public List<GuiSlot> parseSlots(ConfigurationSection section) {
        return CustomSlotTypes.parseSlots(section);
    }

    private boolean isBorderSlot(int slot) {
        int row = slot / 9;
        int col = slot % 9;
        int totalRows = inventory.getSize() / 9;
        return row == 0 || row == totalRows - 1 || col == 0 || col == 8;
    }

    private @Nullable Set<Integer> parseOrderPlaces() {
        List<String> rows = ordersConfig.getStringList("order-places");
        if (rows.isEmpty()) {
            return null;
        }

        Set<Integer> parsed = new HashSet<>();
        for (int row = 0; row < rows.size(); row++) {
            String line = rows.get(row);
            if (line == null) {
                continue;
            }
            String cleaned = line.replaceAll("\\s+", "");
            for (int col = 0; col < cleaned.length() && col < 9; col++) {
                if (cleaned.charAt(col) != '1') {
                    continue;
                }
                int slot = row * 9 + col;
                if (slot >= inventory.getSize()) {
                    break;
                }
                parsed.add(slot);
            }
        }

        return parsed.isEmpty() ? null : parsed;
    }

    private boolean matchesSearchFilter(@NotNull Order order) {
        if (search == null || search.isBlank()) {
            return true;
        }
        return order.orderItem().searchMaterial(search);
    }

    private @NotNull ItemStack createSearchItem(@NotNull GuiSlot def) {
        String safeSearch = MiniMessage.miniMessage().escapeTags(
                search == null ? Messages.raw(plugin, "orders.search-none") : search
        );
        return createStaticItem(def, Map.of("search", safeSearch));
    }

    private @NotNull ItemStack createFilterItem(@NotNull GuiSlot def) {
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("most_per_item", selectionLabel(
                sortMode == SortMode.PRICE_PER_ITEM,
                Messages.raw(plugin, SortMode.PRICE_PER_ITEM.languageKey())
        ));
        placeholders.put("most_paid", selectionLabel(
                sortMode == SortMode.TOTAL_PRICE,
                Messages.raw(plugin, SortMode.TOTAL_PRICE.languageKey())
        ));
        placeholders.put("sort", Messages.raw(plugin, sortMode.languageKey()));

        Material material = def.material() == null ? Material.BARRIER : def.material();
        ItemStack item = ItemStack.of(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.customName(ColorUtil.parse(player, def.name(), placeholders));
            meta.lore(def.lore().stream()
                    .filter(line -> line != null)
                    .map(line -> {
                        boolean selected = (line.contains("%most_per_item%") && sortMode == SortMode.PRICE_PER_ITEM)
                                || (line.contains("%most_paid%") && sortMode == SortMode.TOTAL_PRICE);
                        String processed = selected ? stripBullet(line) : line;
                        return ColorUtil.parse(player, processed, placeholders);
                    })
                    .toList());
            meta.setEnchantmentGlintOverride(def.glow());
            item.setItemMeta(meta);
        }
        return item;
    }

    private String stripBullet(String line) {
        return line.replaceFirst("^(\\s*(?:<[^>]+>\\s*)*)-\\s*", "$1");
    }

    private String selectionLabel(boolean selected, String label) {
        return Messages.raw(plugin, selected ? "sorting.selected" : "sorting.unselected", Map.of("label", label));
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

    private @NotNull ItemStack createOrderItem(@NotNull Order order) {
        return plugin.renderOrderItem(order);
    }

    private enum SortMode {
        PRICE_PER_ITEM("sorting.price-per-item", Comparator
                .comparingDouble(Order::pricePerItem)
                .reversed()
                .thenComparing(Order::orderUuid)),
        TOTAL_PRICE("sorting.total-price", Comparator
                .comparingDouble(Order::totalPrice)
                .reversed()
                .thenComparing(Order::orderUuid));

        private final String languageKey;
        private final Comparator<Order> comparator;

        SortMode(String languageKey, Comparator<Order> comparator) {
            this.languageKey = languageKey;
            this.comparator = comparator;
        }

        public String languageKey() {
            return languageKey;
        }

        public Comparator<Order> comparator() {
            return comparator;
        }

        public SortMode next() {
            return this == PRICE_PER_ITEM ? TOTAL_PRICE : PRICE_PER_ITEM;
        }
    }
}
