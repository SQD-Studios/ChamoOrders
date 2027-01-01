package com.sqdstudios.chamoorders.databases;

import com.sqdstudios.chamoorders.api.model.Order;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NonNull;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public interface DatabaseManager {
    void connect();

    void disconnect();

    @NonNull CompletableFuture<@NonNull List<@NonNull Order>> getAllOrders();

    @NonNull CompletableFuture<Void> addOrder(@NonNull Order order);

    @NonNull CompletableFuture<Void> updateOrderProgress(@NonNull Order order);

    @NonNull CompletableFuture<Void> appendOrderProgress(@NonNull Order order, @NonNull List<@NonNull ItemStack> addedItems);

    @NonNull CompletableFuture<Void> removeOrder(@NonNull Order order);
}
