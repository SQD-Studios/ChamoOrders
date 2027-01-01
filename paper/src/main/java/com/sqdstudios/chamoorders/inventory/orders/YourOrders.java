package com.sqdstudios.chamoorders.inventory.orders;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.Messages;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.api.model.OrderItem;
import com.sqdstudios.chamoorders.orders.ItemRules;
import com.sqdstudios.chamoorders.orders.OrderManager;
import com.sqdstudios.sqdlib.paper.chamogui.config.GuiSlot;
import com.sqdstudios.sqdlib.paper.chamogui.config.SlotType;
import com.sqdstudios.sqdlib.paper.chamogui.listener.GuiListener;
import com.sqdstudios.sqdlib.paper.dialog.SimpleDialog;
import com.sqdstudios.sqdlib.paper.dialog.donutsmp.EnchantmentChoiceDialog;
import com.sqdstudios.sqdlib.paper.dialog.donutsmp.OneChoiceDialog;
import com.sqdstudios.sqdlib.paper.econ.EconomyUtil;
import com.sqdstudios.sqdlib.paper.util.ColorUtil;
import com.sqdstudios.sqdlib.paper.util.SchedulerUtil;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.*;

public class YourOrders implements GuiListener.ChamoGui {

    private final Inventory inventory;
    private final YamlConfiguration config;
    private final Plugin plugin;
    private final ChamoOrdersPlugin chamoPlugin;
    private final Player player;
    private final MainOrder mainOrder;
    private final OrderManager orderManager;

    private final Map<Integer, Order> orderMap = new HashMap<>();
    private final Set<Integer> newOrderSlots = new HashSet<>();
    private final Set<Integer> blockedOrderSlots = new HashSet<>();

    private final int previousPageSlot;
    private final int nextPageSlot;
    private final int backSlot;
    private final GuiSlot newOrderDef;
    private final GuiSlot cannotCreateDef;
    private final GuiSlot previousPageDef;
    private final GuiSlot nextPageDef;
    private final GuiSlot backDef;

    private List<PageLayout> pages = List.of();
    private int currentPage = 0;
    private boolean currentHasPrev = false;
    private boolean currentHasNext = false;

    public YourOrders(Plugin plugin, Player player, MainOrder mainOrder) {
        this.plugin = plugin;
        this.chamoPlugin = (ChamoOrdersPlugin) plugin;
        this.player = player;
        this.mainOrder = mainOrder;
        this.orderManager = chamoPlugin.getOrderManager();
        this.config = chamoPlugin.getUiConfig("ui/inv/yourorders.yml");

        this.inventory = Bukkit.createInventory(
                this,
                config.getInt("size", 54),
                ColorUtil.parse(player, config.getString("title", "<dark_gray>Your Orders"))
        );

        this.newOrderDef = readSlot("new-order", 0, Material.GRAY_STAINED_GLASS_PANE,
                "<aqua>Create a new order");
        this.cannotCreateDef = readSlot("no-permission-for-more-orders", 0,
                Material.RED_STAINED_GLASS_PANE, "<red>You cannot have more orders");
        this.previousPageDef = readSlot("navigation.previous-page", 48,
                Material.RED_STAINED_GLASS_PANE, "<b><red>Previous Page");
        this.nextPageDef = readSlot("navigation.next-page", 50,
                Material.GREEN_STAINED_GLASS_PANE, "<b><green>Next Page");
        this.backDef = readSlot("navigation.back", 53, Material.ARROW, "<white>Back");

        this.previousPageSlot = previousPageDef.slot();
        this.nextPageSlot = nextPageDef.slot();
        this.backSlot = backDef.slot();

        refresh();

        orderManager.whenLoaded().thenRun(() -> SchedulerUtil.runForEntity(plugin, player, () -> {
            reloadItems();
            refresh();
        }, () -> {
        }));
    }

    private void reloadItems() {
        this.currentPage = 0;
        this.pages = buildPages(orderManager.getPlayerOrders(player));
    }

    private record PageLayout(List<Integer> slots, List<Order> orders, boolean hasPrev, boolean hasNext) {
    }

    private List<PageLayout> buildPages(List<Order> orders) {
        List<Integer> baseSlots = orderSlots(false, false);
        if (orders.size() <= baseSlots.size()) {
            return List.of(new PageLayout(baseSlots, orders, false, false));
        }

        List<PageLayout> pages = new ArrayList<>();
        int index = 0;
        int pageIndex = 0;
        while (index < orders.size()) {
            boolean hasPrev = pageIndex > 0;
            List<Integer> slotsWithoutNext = orderSlots(hasPrev, false);
            int remaining = orders.size() - index;

            List<Integer> slots;
            boolean hasNext;
            if (remaining <= slotsWithoutNext.size()) {
                slots = slotsWithoutNext;
                hasNext = false;
            } else {
                slots = orderSlots(hasPrev, true);
                hasNext = true;
                if (slots.isEmpty()) {
                    slots = slotsWithoutNext;
                    hasNext = false;
                }
            }

            int capacity = Math.max(1, slots.size());
            int end = Math.min(index + capacity, orders.size());
            pages.add(new PageLayout(slots, new ArrayList<>(orders.subList(index, end)), hasPrev, hasNext));
            index = end;
            pageIndex++;
        }
        return pages;
    }

    private List<Integer> orderSlots(boolean reservePreviousPage, boolean reserveNextPage) {
        List<Integer> slots = new ArrayList<>();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (slot == backSlot) {
                continue;
            }
            if (reservePreviousPage && slot == previousPageSlot) {
                continue;
            }
            if (reserveNextPage && slot == nextPageSlot) {
                continue;
            }
            slots.add(slot);
        }
        return slots;
    }

    public void refresh() {
        inventory.clear();
        orderMap.clear();
        newOrderSlots.clear();
        blockedOrderSlots.clear();

        List<PageLayout> currentPages = pages;
        if (currentPages.isEmpty()) {
            currentPages = List.of(new PageLayout(orderSlots(false, false), List.of(), false, false));
        }
        if (currentPage >= currentPages.size()) {
            currentPage = currentPages.size() - 1;
        }
        if (currentPage < 0) {
            currentPage = 0;
        }

        PageLayout layout = currentPages.get(currentPage);
        currentHasPrev = layout.hasPrev();
        currentHasNext = layout.hasNext();

        List<Integer> available = layout.slots();
        List<Order> pageOrders = layout.orders();

        int index = 0;
        for (Order order : pageOrders) {
            if (index >= available.size()) {
                break;
            }
            int slot = available.get(index++);
            orderMap.put(slot, order);
            inventory.setItem(slot, chamoPlugin.renderOrderItem(order));
        }

        Map<String, String> counters = new HashMap<>();
        int maxOrders = OrderManager.resolveMaxOrders(chamoPlugin, player);
        int currentOrders = orderManager.countPlayerOrders(player);
        counters.put("current_orders", String.valueOf(currentOrders));
        counters.put("max_orders", OrderManager.formatMaxOrders(maxOrders));

        int remainingCapacity = maxOrders < 0 ? Integer.MAX_VALUE : Math.max(0, maxOrders - currentOrders);

        while (index < available.size()) {
            int slot = available.get(index++);
            if (remainingCapacity > 0) {
                placeItemAt(slot, newOrderDef, counters);
                newOrderSlots.add(slot);
                if (remainingCapacity != Integer.MAX_VALUE) {
                    remainingCapacity--;
                }
            } else {
                placeItemAt(slot, cannotCreateDef, counters);
                blockedOrderSlots.add(slot);
            }
        }

        if (currentHasPrev) {
            placeSlot(previousPageDef, counters);
        }
        if (currentHasNext) {
            placeSlot(nextPageDef, counters);
        }

        placeSlot(backDef, counters);
    }

    private boolean canCreateMoreOrders() {
        int maxOrders = OrderManager.resolveMaxOrders(chamoPlugin, player);
        return maxOrders < 0 || orderManager.countPlayerOrders(player) < maxOrders;
    }

    private GuiSlot readSlot(String path, int fallbackSlot, Material fallbackMaterial, String fallbackName) {
        ConfigurationSection section = config.getConfigurationSection(path);
        int slot = section == null ? fallbackSlot : section.getInt("slot", fallbackSlot);
        Material material = fallbackMaterial;
        String name = fallbackName;
        List<String> lore = List.of();
        boolean glow = false;

        if (section != null) {
            Material configured = Material.matchMaterial(section.getString("material", fallbackMaterial.name()));
            if (configured != null) {
                material = configured;
            }
            name = section.getString("name", fallbackName);
            lore = section.getStringList("lore").stream()
                    .filter(Objects::nonNull)
                    .toList();
            glow = section.getBoolean("glow", false);
        }

        return new GuiSlot(new SlotType.Decorative(), slot, material, name, lore, glow);
    }

    private void placeSlot(GuiSlot def, Map<String, String> placeholders) {
        placeItemAt(def.slot(), def, placeholders);
    }

    private void placeItemAt(int slot, GuiSlot def, Map<String, String> placeholders) {
        if (slot < 0 || slot >= inventory.getSize()) {
            return;
        }
        ItemStack item = ItemStack.of(def.material() == null ? Material.STONE : def.material());
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.customName(ColorUtil.parse(player, def.name(), placeholders));
            meta.lore(def.lore().stream()
                    .map(line -> ColorUtil.parse(player, line, placeholders))
                    .toList());
            meta.setEnchantmentGlintOverride(def.glow());
            item.setItemMeta(meta);
        }
        inventory.setItem(slot, item);
    }

    public void open() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            reloadItems();
            refresh();
            player.openInventory(inventory);
        }, () -> {
        });
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null || !(event.getClickedInventory().getHolder() instanceof YourOrders)) {
            return;
        }

        int slot = event.getRawSlot();

        Order order = orderMap.get(slot);
        if (order != null) {
            new OrderManage(chamoPlugin, player, order, this, mainOrder).open();
            return;
        }

        if (currentHasPrev && slot == previousPageSlot) {
            currentPage--;
            refresh();
            return;
        }
        if (currentHasNext && slot == nextPageSlot) {
            currentPage++;
            refresh();
            return;
        }
        if (slot == backSlot) {
            openMainOrder();
            return;
        }
        if (newOrderSlots.contains(slot)) {
            if (!canCreateMoreOrders()) {
                sendOrderLimitMessage();
                refresh();
                return;
            }
            startCreateOrder();
            return;
        }
        if (blockedOrderSlots.contains(slot)) {
            if (canCreateMoreOrders()) {
                startCreateOrder();
            } else {
                sendOrderLimitMessage();
            }
        }
    }

    private void sendOrderLimitMessage() {
        int maxOrders = OrderManager.resolveMaxOrders(chamoPlugin, player);
        player.sendMessage(Messages.parse(chamoPlugin, player, "orders.limit-reached",
                Map.of("max", OrderManager.formatMaxOrders(maxOrders))));
    }

    private void openMainOrder() {
        SchedulerUtil.runForEntity(plugin, player, () -> {
            player.closeInventory();
            if (mainOrder != null) {
                mainOrder.open();
            }
        }, () -> {
        });
    }

    private void startCreateOrder() {
        if (!canCreateMoreOrders()) {
            player.sendMessage(Messages.parse(chamoPlugin, player, "orders.cannot-create-more"));
            return;
        }

        List<Material> materials = ItemRules.getAllowedMaterials(chamoPlugin);

        OneChoiceDialog.builder(
                        Messages.parse(chamoPlugin, player, "dialogs.create.select-item-title"),
                        materials,
                        material -> ItemStack.of(material).displayName()
                )
                .onChoose((_, material) -> runOnPlayer(() -> proceedToEnchantments(material)))
                .build()
                .open(player);
    }

    private void proceedToEnchantments(Material material) {
        ItemStack preview = ItemStack.of(material);
        List<Enchantment> allowed = RegistryAccess.registryAccess()
                .getRegistry(RegistryKey.ENCHANTMENT)
                .stream()
                .filter(enchantment -> enchantment.canEnchantItem(preview))
                .filter(enchantment -> ItemRules.isEnchantmentAllowed(chamoPlugin, enchantment))
                .toList();

        if (allowed.isEmpty()) {
            proceedToAmount(material, Map.of());
            return;
        }

        Set<Enchantment> allowedEnchantments = Set.copyOf(allowed);
        EnchantmentChoiceDialog.builder()
                .title(Messages.parse(chamoPlugin, player, "dialogs.create.choose-enchantments-title"))
                .filter(allowedEnchantments::contains)
                .onContinue((_, enchantments) -> runOnPlayer(() -> handleChosenEnchantments(material, enchantments)))
                .onSkip(_ -> runOnPlayer(() -> proceedToAmount(material, Map.of())))
                .build()
                .open(player);
    }

    private void handleChosenEnchantments(Material material, Map<Enchantment, Integer> enchantments) {
        if (!ItemRules.areEnchantmentsAllowed(chamoPlugin, enchantments)) {
            int maxEnchants = ItemRules.getMaxEnchantments(chamoPlugin);
            if (maxEnchants >= 0 && enchantments.size() > maxEnchants) {
                player.sendMessage(Messages.parse(chamoPlugin, player, "orders.enchantments-max",
                        Map.of("max", String.valueOf(maxEnchants))));
            } else {
                player.sendMessage(Messages.parse(chamoPlugin, player, "orders.enchantments-not-allowed"));
            }
            proceedToEnchantments(material);
            return;
        }
        proceedToAmount(material, enchantments);
    }

    private void proceedToAmount(Material material, Map<Enchantment, Integer> enchantments) {
        SimpleDialog.getInput(
                Messages.parse(chamoPlugin, player, "dialogs.create.choose-amount-title"),
                player,
                "chooseamountforneworder",
                Messages.parse(chamoPlugin, player, "dialogs.create.amount-label"),
                "1",
                input -> {
                    if (input == null) {
                        return;
                    }
                    player.closeDialog();
                    runOnPlayer(() -> {
                        try {
                            int amount = Integer.parseInt(input.trim());
                            if (amount <= 0) {
                                throw new NumberFormatException();
                            }
                            proceedToPrice(material, enchantments, amount);
                        } catch (NumberFormatException exception) {
                            player.sendMessage(Messages.parse(chamoPlugin, player, "orders.invalid-amount"));
                            proceedToAmount(material, enchantments);
                        }
                    });
                }
        );
    }

    private void proceedToPrice(Material material, Map<Enchantment, Integer> enchantments, int amount) {
        SimpleDialog.getInput(
                Messages.parse(chamoPlugin, player, "dialogs.create.choose-price-title"),
                player,
                "choosepriceforneworder",
                Messages.parse(chamoPlugin, player, "dialogs.create.price-label"),
                null,
                input -> {
                    if (input == null) {
                        return;
                    }
                    player.closeDialog();
                    runOnPlayer(() -> {
                        try {
                            double price = Double.parseDouble(input.trim());
                            if (!Double.isFinite(price) || price <= 0) {
                                throw new NumberFormatException();
                            }
                            double total = price * amount;
                            if (!Double.isFinite(total) || total <= 0) {
                                throw new NumberFormatException();
                            }
                            confirmOrder(material, enchantments, amount, price, total);
                        } catch (NumberFormatException exception) {
                            player.sendMessage(Messages.parse(chamoPlugin, player, "orders.invalid-price"));
                            proceedToPrice(material, enchantments, amount);
                        }
                    });
                }
        );
    }

    private void confirmOrder(Material material, Map<Enchantment, Integer> enchantments, int amount,
                              double pricePerItem, double total) {
        Component itemName = ItemStack.of(material).displayName();
        String serializedItemName = MiniMessage.miniMessage().serialize(itemName);
        Component title = Messages.parse(chamoPlugin, player, "dialogs.create.confirm-title");
        List<Component> lines = List.of(
                Messages.parse(chamoPlugin, player, "dialogs.create.confirm-item", Map.of("item", serializedItemName)),
                Messages.parse(chamoPlugin, player, "dialogs.create.confirm-amount",
                        Map.of("amount", String.valueOf(amount))),
                Messages.parse(chamoPlugin, player, "dialogs.create.confirm-price",
                        Map.of("price", String.valueOf(pricePerItem))),
                Messages.parse(chamoPlugin, player, "dialogs.create.confirm-total",
                        Map.of("total", String.valueOf(total)))
        );

        ConfirmationDialog.open(chamoPlugin, title, lines, player, yes -> {
            player.closeDialog();
            if (!Boolean.TRUE.equals(yes)) {
                return;
            }
            runOnPlayer(() -> finalizeOrder(material, enchantments, amount, pricePerItem, total));
        });
    }

    private void finalizeOrder(Material material, Map<Enchantment, Integer> enchantments, int amount,
                               double pricePerItem, double total) {
        if (!canCreateMoreOrders()) {
            player.sendMessage(Messages.parse(chamoPlugin, player, "orders.cannot-create-more"));
            return;
        }

        EconomyUtil.TransactionType transaction = EconomyUtil.withdrawPlayer(player, total);
        if (!transaction.isSuccess()) {
            player.sendMessage(Messages.parse(chamoPlugin, player, "orders.not-enough-money",
                    Map.of("total", String.valueOf(total))));
            return;
        }

        Order order = new Order(
                new OrderItem(material, enchantments),
                pricePerItem,
                amount,
                0,
                0,
                player,
                UUID.randomUUID()
        );
        orderManager.addOrder(order);

        player.sendMessage(Messages.parse(chamoPlugin, player, "orders.created", Map.of(
                "amount", String.valueOf(amount),
                "material", material.name().toLowerCase().replace('_', ' '),
                "price", String.valueOf(pricePerItem)
        )));

        SchedulerUtil.runForEntity(plugin, player, () -> {
            reloadItems();
            refresh();
            player.openInventory(inventory);
        }, () -> {
        });
    }

    private void runOnPlayer(Runnable task) {
        SchedulerUtil.runForEntity(plugin, player, task, () -> {
        });
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
