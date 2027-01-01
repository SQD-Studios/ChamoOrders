package com.sqdstudios.chamoorders.api;

import com.sqdstudios.chamoorders.api.model.Order;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@NullMarked
public interface OrderManager {

    CompletableFuture<Void> whenLoaded();

    List<Order> getAllOrders();

    List<Order> getActiveOrders();

    List<Order> getPlayerOrders(OfflinePlayer player);

    int countPlayerOrders(OfflinePlayer player);

    @Nullable Order getOrder(@Nullable UUID orderUuid);

    CompletableFuture<Void> addOrder(Order order);

    DeliveryResult deliver(UUID orderUuid, List<ItemStack> offeredItems, Player supplier);

    CollectionResult collect(UUID orderUuid, Player collector);

    CancelResult cancel(UUID orderUuid, Player owner);

    CancelResult adminCancel(UUID orderUuid);

    record DeliveryResult(
            boolean success,
            @Nullable Order order,
            int delivered,
            double payout,
            boolean completed,
            @Nullable String error
    ) {
        public static DeliveryResult failure(String error) {
            return new DeliveryResult(false, null, 0, 0, false, error);
        }
    }

    record CollectionResult(
            boolean success,
            @Nullable Order order,
            int collected,
            boolean removed,
            @Nullable String message
    ) {
        public static CollectionResult failure(String message) {
            return new CollectionResult(false, null, 0, false, message);
        }
    }

    record CancelResult(
            boolean success,
            @Nullable Order order,
            int itemsReturned,
            double refunded,
            @Nullable String error
    ) {
        public static CancelResult failure(String error) {
            return new CancelResult(false, null, 0, 0, error);
        }
    }
}
