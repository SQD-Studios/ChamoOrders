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
        } else if (!(pendingItems instanceof OwnedItemList)) {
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
        return copy.isEmpty() ? List.of() : new OwnedItems(copy);
    }

    private interface OwnedItemList {
    }

    private static final class OwnedItems extends java.util.AbstractList<ItemStack>
            implements java.util.RandomAccess, OwnedItemList {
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

    private static final class ConcatItems extends java.util.AbstractList<ItemStack>
            implements OwnedItemList {
        private final List<ItemStack> left;
        private final List<ItemStack> right;
        private final int size;
        private final int height;

        private ConcatItems(List<ItemStack> left, List<ItemStack> right) {
            this.left = left;
            this.right = right;
            this.size = left.size() + right.size();
            this.height = Math.max(heightOf(left), heightOf(right)) + 1;
        }

        private static int heightOf(List<ItemStack> list) {
            if (list instanceof ConcatItems concat) {
                return concat.height;
            }
            return list.isEmpty() ? 0 : 1;
        }

        private static List<ItemStack> concat(List<ItemStack> left, List<ItemStack> right) {
            if (left.isEmpty()) {
                return right;
            }
            if (right.isEmpty()) {
                return left;
            }

            int leftHeight = heightOf(left);
            int rightHeight = heightOf(right);
            if (leftHeight > rightHeight + 1 && left instanceof ConcatItems leftNode) {
                return balance(leftNode.left, concat(leftNode.right, right));
            }
            if (rightHeight > leftHeight + 1 && right instanceof ConcatItems rightNode) {
                return balance(concat(left, rightNode.left), rightNode.right);
            }
            return new ConcatItems(left, right);
        }

        private static List<ItemStack> balance(List<ItemStack> left, List<ItemStack> right) {
            int leftHeight = heightOf(left);
            int rightHeight = heightOf(right);
            if (leftHeight > rightHeight + 1 && left instanceof ConcatItems leftNode) {
                if (heightOf(leftNode.left) >= heightOf(leftNode.right)) {
                    return new ConcatItems(leftNode.left, new ConcatItems(leftNode.right, right));
                }
                if (leftNode.right instanceof ConcatItems middle) {
                    return new ConcatItems(
                            new ConcatItems(leftNode.left, middle.left),
                            new ConcatItems(middle.right, right)
                    );
                }
            }
            if (rightHeight > leftHeight + 1 && right instanceof ConcatItems rightNode) {
                if (heightOf(rightNode.right) >= heightOf(rightNode.left)) {
                    return new ConcatItems(new ConcatItems(left, rightNode.left), rightNode.right);
                }
                if (rightNode.left instanceof ConcatItems middle) {
                    return new ConcatItems(
                            new ConcatItems(left, middle.left),
                            new ConcatItems(middle.right, rightNode.right)
                    );
                }
            }
            return new ConcatItems(left, right);
        }

        @Override
        public ItemStack get(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException(index);
            }
            List<ItemStack> node = this;
            int remaining = index;
            while (node instanceof ConcatItems concat) {
                int leftSize = concat.left.size();
                if (remaining < leftSize) {
                    node = concat.left;
                } else {
                    remaining -= leftSize;
                    node = concat.right;
                }
            }
            return node.get(remaining);
        }

        @Override
        public int size() {
            return size;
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
        List<ItemStack> combined = ConcatItems.concat(pendingItems, copyItems(addedItems));
        return new Order(orderItem, pricePerItem, amount, newDelivered, collected, owner, orderUuid, combined);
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
