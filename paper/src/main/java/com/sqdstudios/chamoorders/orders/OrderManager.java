package com.sqdstudios.chamoorders.orders;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.Messages;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.databases.DatabaseManager;
import com.sqdstudios.sqdlib.paper.econ.EconomyUtil;
import com.sqdstudios.sqdlib.paper.util.LoggerUtil;
import com.sqdstudios.sqdlib.paper.util.SchedulerUtil;
import com.sqdstudios.sqdlib.util.log.LogType;
import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public final class OrderManager implements com.sqdstudios.chamoorders.api.OrderManager {

    private final ChamoOrdersPlugin plugin;
    private final DatabaseManager databaseManager;
    private final Map<UUID, Order> orders = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> ordersByPlayer = new ConcurrentHashMap<>();
    private final Set<UUID> activeOrderIds = ConcurrentHashMap.newKeySet();
    private final CompletableFuture<Void> loaded;

    private static final long LIMIT_CACHE_MILLIS = 5000;
    private static final Map<UUID, CachedLimit> LIMIT_CACHE = new ConcurrentHashMap<>();

    private record CachedLimit(int value, long expiresAt) {
    }

    public OrderManager(ChamoOrdersPlugin plugin, DatabaseManager databaseManager) {
        this.plugin = plugin;
        this.databaseManager = databaseManager;
        this.loaded = databaseManager.getAllOrders().handle((dbOrders, throwable) -> {
            if (throwable != null) {
                LoggerUtil.log(LogType.WARNING, "Could not load orders from the database: " + throwable);
                return null;
            }
            if (dbOrders != null) {
                for (Order order : dbOrders) {
                    cacheOrder(order);
                }
            }
            return null;
        });
    }

    public static void clearCaches() {
        LIMIT_CACHE.clear();
    }

    private synchronized void cacheOrder(@NonNull Order order) {
        Order previous = orders.put(order.orderUuid(), order);
        if (previous != null) {
            removeFromOwnerIndex(previous);
        }
        ordersByPlayer
                .computeIfAbsent(order.owner().getUniqueId(), ignored -> ConcurrentHashMap.newKeySet())
                .add(order.orderUuid());
        if (order.remaining() > 0) {
            activeOrderIds.add(order.orderUuid());
        } else {
            activeOrderIds.remove(order.orderUuid());
        }
    }

    private synchronized void uncacheOrder(@NonNull UUID orderUuid) {
        Order removed = orders.remove(orderUuid);
        if (removed != null) {
            removeFromOwnerIndex(removed);
        }
        activeOrderIds.remove(orderUuid);
    }

    private void removeFromOwnerIndex(@NonNull Order order) {
        UUID ownerId = order.owner().getUniqueId();
        Set<UUID> owned = ordersByPlayer.get(ownerId);
        if (owned != null) {
            owned.remove(order.orderUuid());
            if (owned.isEmpty()) {
                ordersByPlayer.remove(ownerId, owned);
            }
        }
    }

    public @NonNull CompletableFuture<Void> whenLoaded() {
        return loaded;
    }

    public @NonNull List<Order> getAllOrders() {
        return new ArrayList<>(orders.values());
    }

    public int countAllOrders() {
        return orders.size();
    }

    public @NonNull List<Order> getActiveOrders() {
        return activeOrderIds.stream()
                .map(orders::get)
                .filter(Objects::nonNull)
                .toList();
    }

    public int countActiveOrders() {
        return activeOrderIds.size();
    }

    public @NonNull List<Order> getPlayerOrders(@NonNull OfflinePlayer player) {
        Set<UUID> owned = ordersByPlayer.get(player.getUniqueId());
        if (owned == null || owned.isEmpty()) {
            return List.of();
        }
        return owned.stream()
                .map(orders::get)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(Order::isFulfilled).thenComparing(Order::orderUuid))
                .toList();
    }

    public int countPlayerOrders(@NonNull OfflinePlayer player) {
        Set<UUID> owned = ordersByPlayer.get(player.getUniqueId());
        return owned == null ? 0 : owned.size();
    }

    public @Nullable Order getOrder(@Nullable UUID orderUuid) {
        if (orderUuid == null) {
            return null;
        }
        return orders.get(orderUuid);
    }

    public @NonNull CompletableFuture<Void> addOrder(@NonNull Order order) {
        cacheOrder(order);
        return databaseManager.addOrder(order);
    }

    public synchronized @NonNull DeliveryResult deliver(@NonNull UUID orderUuid, @NonNull List<ItemStack> offeredItems, @NonNull Player supplier) {
        int offeredAmount = InventoryUtil.totalAmount(offeredItems);
        if (offeredAmount <= 0) {
            return DeliveryResult.failure(Messages.raw(plugin, "orders.no-matching-items"));
        }

        Order current = orders.get(orderUuid);
        if (current == null) {
            return DeliveryResult.failure(Messages.raw(plugin, "orders.not-found"));
        }
        if (current.owner().getUniqueId().equals(supplier.getUniqueId())) {
            return DeliveryResult.failure(Messages.raw(plugin, "orders.cannot-deliver-own"));
        }

        int deliverable = Math.min(offeredAmount, current.remaining());
        if (deliverable <= 0) {
            return DeliveryResult.failure(Messages.raw(plugin, "orders.already-filled"));
        }

        double payout = current.pricePerItem() * deliverable;
        EconomyUtil.TransactionType transaction = EconomyUtil.depositPlayer(supplier, payout);
        if (!transaction.isSuccess()) {
            return DeliveryResult.failure(Messages.raw(plugin, "orders.payment-failed"));
        }

        List<ItemStack> deliveredItems = InventoryUtil.takeItems(offeredItems, deliverable);
        Order updated = current.withDelivered(current.delivered() + deliverable, deliveredItems);
        cacheOrder(updated);
        databaseManager.updateOrderProgress(updated);

        Player owner = current.owner().getPlayer();
        if (owner != null && owner.isOnline()) {
            Component message = Messages.parse(plugin, owner, "orders.received-delivery", Map.of(
                    "amount", String.valueOf(deliverable),
                    "material", prettyMaterial(current),
                    "supplier", supplier.getName() == null ? "Unknown" : supplier.getName()
            ));
            SchedulerUtil.runForEntity(plugin, owner, () -> owner.sendMessage(message), null);
        }

        return new DeliveryResult(true, updated, deliverable, payout, updated.isFulfilled(), null);
    }

    public synchronized @NonNull CollectionResult collect(@NonNull UUID orderUuid, @NonNull Player collector) {
        Order current = orders.get(orderUuid);
        if (current == null) {
            return CollectionResult.failure(Messages.raw(plugin, "orders.not-found"));
        }
        if (!current.owner().getUniqueId().equals(collector.getUniqueId())) {
            return CollectionResult.failure(Messages.raw(plugin, "orders.cannot-collect-own"));
        }

        int pending = current.pendingCollection();
        if (pending <= 0) {
            return new CollectionResult(false, current, 0, false, Messages.raw(plugin, "orders.nothing-to-collect"));
        }

        return giveCollectedItems(current, pending, collector, Messages.raw(plugin, "orders.collected",
                Map.of("amount", String.valueOf(pending))));
    }

    public synchronized @NonNull CancelResult cancel(@NonNull UUID orderUuid, @NonNull Player owner) {
        Order current = orders.get(orderUuid);
        if (current == null) {
            return CancelResult.failure(Messages.raw(plugin, "orders.not-found"));
        }
        if (!current.owner().getUniqueId().equals(owner.getUniqueId())) {
            return CancelResult.failure(Messages.raw(plugin, "orders.cannot-cancel-own"));
        }

        double refund = current.remainingValue();
        if (refund > 0) {
            EconomyUtil.TransactionType transaction = EconomyUtil.depositPlayer(owner, refund);
            if (!transaction.isSuccess()) {
                return CancelResult.failure(Messages.raw(plugin, "orders.refund-failed"));
            }
        }

        int pending = current.pendingCollection();
        if (pending > 0) {
            InventoryUtil.giveOrDrop(owner, pendingItemStacks(current));
        }

        uncacheOrder(orderUuid);
        databaseManager.removeOrder(current);

        return new CancelResult(true, current, pending, refund, null);
    }

    public synchronized @NonNull CancelResult adminCancel(@NonNull UUID orderUuid) {
        Order current = orders.get(orderUuid);
        if (current == null) {
            return CancelResult.failure(Messages.raw(plugin, "orders.not-found"));
        }

        int pending = current.pendingCollection();
        if (pending > 0) {
            return CancelResult.failure(Messages.raw(plugin, "orders.admin-cancel-pending"));
        }

        double refund = current.remainingValue();
        if (refund > 0) {
            EconomyUtil.TransactionType transaction = EconomyUtil.depositPlayer(current.owner(), refund);
            if (!transaction.isSuccess()) {
                return CancelResult.failure(Messages.raw(plugin, "orders.refund-failed"));
            }
        }

        uncacheOrder(orderUuid);
        databaseManager.removeOrder(current);

        Player onlineOwner = current.owner().getPlayer();
        if (onlineOwner != null && onlineOwner.isOnline()) {
            Component message = Messages.parse(plugin, onlineOwner, "orders.admin-cancelled-owner",
                    Map.of("refund", String.valueOf(refund)));
            SchedulerUtil.runForEntity(plugin, onlineOwner, () -> onlineOwner.sendMessage(message), null);
        }

        return new CancelResult(true, current, 0, refund, null);
    }

    private CollectionResult giveCollectedItems(Order current, int pending, Player collector, String successMessage) {
        Order updated = current.withCollected(current.delivered(), List.of());
        InventoryUtil.giveOrDrop(collector, pendingItemStacks(current));

        boolean removed = updated.isCompletelyCollected();
        if (removed) {
            uncacheOrder(updated.orderUuid());
            databaseManager.removeOrder(updated);
        } else {
            cacheOrder(updated);
            databaseManager.updateOrderProgress(updated);
        }

        return new CollectionResult(true, updated, pending, removed, successMessage);
    }

    private static List<ItemStack> pendingItemStacks(Order order) {
        int pending = order.pendingCollection();
        if (pending <= 0) {
            return List.of();
        }

        List<ItemStack> stored = InventoryUtil.takeItems(order.pendingItems(), pending);
        int storedAmount = InventoryUtil.totalAmount(stored);
        if (storedAmount >= pending) {
            return stored;
        }

        List<ItemStack> items = new ArrayList<>(stored);
        items.addAll(order.orderItem().createItemStacks(pending - storedAmount));
        return items;
    }

    public static int resolveMaxOrders(ChamoOrdersPlugin plugin, Player player) {
        long now = System.currentTimeMillis();
        CachedLimit cached = LIMIT_CACHE.get(player.getUniqueId());
        if (cached != null && cached.expiresAt() > now) {
            return cached.value();
        }

        int highestLimit = Math.max(0, plugin.getConfig().getInt("orders.new-order-settings.order-limit", 90));
        int resolved = plugin.getConfig().getInt("orders.new-order-settings.default-max-orders", 3);
        for (int i = highestLimit; i >= 1; i--) {
            if (player.hasPermission("chamoorders.orderlimit." + i)) {
                resolved = i;
                break;
            }
        }
        LIMIT_CACHE.put(player.getUniqueId(), new CachedLimit(resolved, now + LIMIT_CACHE_MILLIS));
        return resolved;
    }

    public static String formatMaxOrders(int maxOrders) {
        return maxOrders < 0 ? "∞" : String.valueOf(maxOrders);
    }

    private static String prettyMaterial(Order order) {
        return order.orderItem().material().name().toLowerCase().replace('_', ' ');
    }
}
