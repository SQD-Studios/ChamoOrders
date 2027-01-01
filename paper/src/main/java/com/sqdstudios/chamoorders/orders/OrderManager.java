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
import java.util.concurrent.atomic.AtomicLong;

public final class OrderManager implements com.sqdstudios.chamoorders.api.OrderManager {

    private final ChamoOrdersPlugin plugin;
    private final DatabaseManager databaseManager;
    private final Map<UUID, Order> orders = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> ordersByPlayer = new ConcurrentHashMap<>();
    private final Set<UUID> activeOrderIds = ConcurrentHashMap.newKeySet();
    private final CompletableFuture<Void> loaded;

    /**
     * Per-order striped locks. Mutating a single order only contends with operations on orders
     * that hash to the same stripe instead of serializing every order on one global monitor.
     */
    private static final int LOCK_STRIPES = 64;
    private final Object[] orderLocks = createOrderLocks();

    private final AtomicLong cacheVersion = new AtomicLong();
    private final Map<Comparator<Order>, CachedView> activeSortedCache = new ConcurrentHashMap<>();
    private final Map<Comparator<Order>, CachedView> allSortedCache = new ConcurrentHashMap<>();
    private volatile CachedView activeSnapshot;

    private record CachedView(long version, List<Order> orders) {
    }

    private static Object[] createOrderLocks() {
        Object[] locks = new Object[LOCK_STRIPES];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private Object lockFor(@NonNull UUID orderUuid) {
        return orderLocks[Math.floorMod(orderUuid.hashCode(), orderLocks.length)];
    }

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

    private void cacheOrder(@NonNull Order order) {
        synchronized (lockFor(order.orderUuid())) {
            Order previous = orders.put(order.orderUuid(), order);
            if (previous != null) {
                removeFromOwnerIndex(previous);
            }
            addToOwnerIndex(order);
            if (order.remaining() > 0) {
                activeOrderIds.add(order.orderUuid());
            } else {
                activeOrderIds.remove(order.orderUuid());
            }
            cacheVersion.incrementAndGet();
        }
    }

    private void uncacheOrder(@NonNull UUID orderUuid) {
        synchronized (lockFor(orderUuid)) {
            Order removed = orders.remove(orderUuid);
            if (removed != null) {
                removeFromOwnerIndex(removed);
            }
            activeOrderIds.remove(orderUuid);
            cacheVersion.incrementAndGet();
        }
    }

    private void addToOwnerIndex(@NonNull Order order) {
        UUID ownerId = order.owner().getUniqueId();
        UUID orderUuid = order.orderUuid();
        ordersByPlayer.compute(ownerId, (ignored, owned) -> {
            Set<UUID> set = owned == null ? ConcurrentHashMap.newKeySet() : owned;
            set.add(orderUuid);
            return set;
        });
    }

    private void removeFromOwnerIndex(@NonNull Order order) {
        UUID ownerId = order.owner().getUniqueId();
        UUID orderUuid = order.orderUuid();
        ordersByPlayer.computeIfPresent(ownerId, (ignored, owned) -> {
            owned.remove(orderUuid);
            return owned.isEmpty() ? null : owned;
        });
    }

    public @NonNull CompletableFuture<Void> whenLoaded() {
        return loaded;
    }

    public @NonNull List<Order> getAllOrders() {
        return new ArrayList<>(orders.values());
    }

    /**
     * Returns all orders sorted with the given comparator, reusing the previous result until the
     * order cache changes.
     */
    public @NonNull List<Order> getAllOrdersSorted(@NonNull Comparator<Order> comparator) {
        long version = cacheVersion.get();
        CachedView cached = allSortedCache.get(comparator);
        if (cached != null && cached.version() == version) {
            return cached.orders();
        }
        List<Order> sorted = orders.values().stream().sorted(comparator).toList();
        allSortedCache.put(comparator, new CachedView(version, sorted));
        return sorted;
    }

    public int countAllOrders() {
        return orders.size();
    }

    public @NonNull List<Order> getActiveOrders() {
        long version = cacheVersion.get();
        CachedView cached = activeSnapshot;
        if (cached != null && cached.version() == version) {
            return cached.orders();
        }
        List<Order> snapshot = activeOrderIds.stream()
                .map(orders::get)
                .filter(Objects::nonNull)
                .toList();
        activeSnapshot = new CachedView(version, snapshot);
        return snapshot;
    }

    /**
     * Returns active orders sorted with the given comparator, reusing the previous result until
     * the order cache changes.
     */
    public @NonNull List<Order> getActiveOrders(@NonNull Comparator<Order> comparator) {
        long version = cacheVersion.get();
        CachedView cached = activeSortedCache.get(comparator);
        if (cached != null && cached.version() == version) {
            return cached.orders();
        }
        List<Order> sorted = activeOrderIds.stream()
                .map(orders::get)
                .filter(Objects::nonNull)
                .sorted(comparator)
                .toList();
        activeSortedCache.put(comparator, new CachedView(version, sorted));
        return sorted;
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

    public @NonNull DeliveryResult deliver(@NonNull UUID orderUuid, @NonNull List<ItemStack> offeredItems, @NonNull Player supplier) {
        synchronized (lockFor(orderUuid)) {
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
            // Only the newly delivered stacks are persisted; the rest are already stored.
            databaseManager.appendOrderProgress(updated, deliveredItems);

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
    }

    public @NonNull CollectionResult collect(@NonNull UUID orderUuid, @NonNull Player collector) {
        synchronized (lockFor(orderUuid)) {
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
    }

    public @NonNull CancelResult cancel(@NonNull UUID orderUuid, @NonNull Player owner) {
        synchronized (lockFor(orderUuid)) {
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
    }

    public @NonNull CancelResult adminCancel(@NonNull UUID orderUuid) {
        synchronized (lockFor(orderUuid)) {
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
        if (LIMIT_CACHE.size() > 256) {
            LIMIT_CACHE.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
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
