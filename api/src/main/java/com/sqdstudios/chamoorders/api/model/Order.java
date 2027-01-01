package com.sqdstudios.chamoorders.api.model;

import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record Order(
        @NonNull OrderItem orderItem,
        double pricePerItem,
        int amount,
        int delivered,
        int collected,
        @NonNull OfflinePlayer owner,
        @NonNull UUID orderUuid,
        @NonNull List<ItemStack> pendingItems
) {

    public Order {
        orderItem = Objects.requireNonNull(orderItem);
        owner = Objects.requireNonNull(owner);
        orderUuid = Objects.requireNonNull(orderUuid);
        if (pendingItems == null || pendingItems.isEmpty()) {
            pendingItems = List.of();
        } else if (!(pendingItems instanceof OwnedItems)) {
            pendingItems = new OwnedItems(copyItems(pendingItems));
        }
    }

    public Order(
            @NonNull OrderItem orderItem,
            double pricePerItem,
            int amount,
            int delivered,
            int collected,
            @NonNull OfflinePlayer owner,
            @NonNull UUID orderUuid
    ) {
        this(orderItem, pricePerItem, amount, delivered, collected, owner, orderUuid, List.of());
    }

    public Order(
            @NonNull OrderItem orderItem,
            double pricePerItem,
            int amount,
            int delivered,
            @NonNull OfflinePlayer owner,
            @NonNull UUID orderUuid
    ) {
        this(orderItem, pricePerItem, amount, delivered, 0, owner, orderUuid, List.of());
    }

    private static List<ItemStack> copyItems(List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }

        List<ItemStack> copy = new ArrayList<>(items.size());
        for (ItemStack item : items) {
            if (item != null && item.getType() != Material.AIR && item.getAmount() > 0) {
                copy.add(item.clone());
            }
        }
        return copy;
    }

    /**
     * Unmodifiable list that marks items as already owned/cloned by an Order instance.
     * This lets derived orders reuse the existing pending item stacks instead of
     * re-cloning the whole list on every delivery (which made large orders O(n^2)).
     */
    private static final class OwnedItems extends java.util.AbstractList<ItemStack>
            implements java.util.RandomAccess {
        private final List<ItemStack> delegate;

        private OwnedItems(List<ItemStack> delegate) {
            this.delegate = delegate;
        }

        @Override
        public ItemStack get(int index) {
            return delegate.get(index);
        }

        @Override
        public int size() {
            return delegate.size();
        }
    }

    public int remaining() {
        return Math.max(0, amount - delivered);
    }

    public int pendingCollection() {
        return Math.max(0, delivered - collected);
    }

    public boolean isFulfilled() {
        return remaining() <= 0;
    }

    public boolean isCompletelyCollected() {
        return delivered >= amount && collected >= amount;
    }

    public double totalPrice() {
        return pricePerItem * amount;
    }

    public double remainingValue() {
        return pricePerItem * remaining();
    }

    public @NonNull Order withDelivered(int newDelivered, @NonNull List<ItemStack> addedItems) {
        List<ItemStack> combined = new ArrayList<>(pendingItems.size() + addedItems.size());
        combined.addAll(pendingItems);
        combined.addAll(copyItems(addedItems));
        return new Order(orderItem, pricePerItem, amount, newDelivered, collected, owner, orderUuid,
                new OwnedItems(combined));
    }

    public @NonNull Order withDelivered(int newDelivered) {
        return new Order(orderItem, pricePerItem, amount, newDelivered, collected, owner, orderUuid, pendingItems);
    }

    public @NonNull Order withCollected(int newCollected, @NonNull List<ItemStack> newPendingItems) {
        return new Order(orderItem, pricePerItem, amount, delivered, newCollected, owner, orderUuid, newPendingItems);
    }

    public @NonNull Order withCollected(int newCollected) {
        return new Order(orderItem, pricePerItem, amount, delivered, newCollected, owner, orderUuid, pendingItems);
    }
}
