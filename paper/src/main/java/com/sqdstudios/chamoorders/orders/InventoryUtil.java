package com.sqdstudios.chamoorders.orders;

import com.sqdstudios.chamoorders.api.model.OrderItem;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public final class InventoryUtil {

    private static final int MAX_SHULKER_DEPTH = 16;

    private InventoryUtil() {
    }

    public static void giveOrDrop(Player player, Collection<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return;
        }

        List<ItemStack> toGive = new ArrayList<>();
        for (ItemStack item : items) {
            if (item != null && item.getType() != Material.AIR && item.getAmount() > 0) {
                toGive.add(item.clone());
            }
        }
        if (toGive.isEmpty()) {
            return;
        }

        Map<Integer, ItemStack> leftover = player.getInventory().addItem(toGive.toArray(ItemStack[]::new));
        leftover.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
    }

    public static List<ItemStack> excessItems(List<ItemStack> items, int keepAmount) {
        List<ItemStack> excess = new ArrayList<>();
        int remainingToKeep = Math.max(0, keepAmount);

        for (ItemStack item : items) {
            if (item == null || item.getType() == Material.AIR) {
                continue;
            }

            int amount = item.getAmount();
            int kept = Math.min(amount, remainingToKeep);
            remainingToKeep -= kept;
            int extra = amount - kept;

            if (extra > 0) {
                ItemStack clone = item.clone();
                clone.setAmount(extra);
                excess.add(clone);
            }
        }
        return excess;
    }

    public static List<ItemStack> takeItems(Collection<ItemStack> items, int amount) {
        List<ItemStack> taken = new ArrayList<>();
        int remaining = Math.max(0, amount);
        if (items == null) {
            return taken;
        }

        for (ItemStack item : items) {
            if (remaining <= 0) {
                break;
            }
            if (item == null || item.getType() == Material.AIR || item.getAmount() <= 0) {
                continue;
            }

            int keep = Math.min(item.getAmount(), remaining);
            if (keep > 0) {
                ItemStack clone = item.clone();
                clone.setAmount(keep);
                taken.add(clone);
                remaining -= keep;
            }
        }
        return taken;
    }

    public static int totalAmount(Collection<ItemStack> items) {
        int total = 0;
        for (ItemStack item : items) {
            if (item != null && item.getType() != Material.AIR) {
                total += item.getAmount();
            }
        }
        return total;
    }

    public static ExtractionResult extractForOrder(Collection<ItemStack> offered, OrderItem orderItem, int maxAccept) {
        List<ItemStack> accepted = new ArrayList<>();
        List<ItemStack> returned = new ArrayList<>();
        ExtractionState state = new ExtractionState(orderItem, Math.max(0, maxAccept), accepted);

        if (offered != null) {
            for (ItemStack stack : offered) {
                if (stack == null || stack.getType() == Material.AIR || stack.getAmount() <= 0) {
                    continue;
                }
                ItemStack leftover = processStack(stack, state, 0);
                if (leftover != null && leftover.getType() != Material.AIR && leftover.getAmount() > 0) {
                    returned.add(leftover);
                }
            }
        }

        return new ExtractionResult(accepted, returned);
    }

    private static @Nullable ItemStack processStack(ItemStack stack, ExtractionState state, int depth) {
        if (stack == null || stack.getType() == Material.AIR || stack.getAmount() <= 0) {
            return null;
        }
        if (state.remaining <= 0) {
            return stack.clone();
        }

        if (state.orderItem.canItemStackBeUsed(stack)) {
            int amount = stack.getAmount();
            int acceptedAmount = Math.min(amount, state.remaining);
            if (acceptedAmount > 0) {
                ItemStack acceptedStack = stack.clone();
                acceptedStack.setAmount(acceptedAmount);
                state.accepted.add(acceptedStack);
                state.remaining -= acceptedAmount;
            }

            int leftover = amount - acceptedAmount;
            if (leftover <= 0) {
                return null;
            }
            ItemStack leftoverStack = stack.clone();
            leftoverStack.setAmount(leftover);
            return leftoverStack;
        }

        if (stack.getAmount() == 1 && isShulkerBox(stack.getType()) && depth < MAX_SHULKER_DEPTH) {
            return processShulkerBox(stack, state, depth);
        }

        return stack.clone();
    }

    private static ItemStack processShulkerBox(ItemStack stack, ExtractionState state, int depth) {
        ItemStack single = stack.clone();
        single.setAmount(1);

        ItemMeta meta = single.getItemMeta();
        if (!(meta instanceof BlockStateMeta blockStateMeta)) {
            return stack.clone();
        }

        BlockState blockState = blockStateMeta.getBlockState();
        if (!(blockState instanceof Container container)) {
            return stack.clone();
        }

        int remainingBefore = state.remaining;
        Inventory inventory = container.getInventory();
        for (int slot = 0; slot < inventory.getSize() && state.remaining > 0; slot++) {
            ItemStack content = inventory.getItem(slot);
            if (content == null || content.getType() == Material.AIR) {
                continue;
            }

            ItemStack leftover = processStack(content, state, depth + 1);
            if (leftover == null || leftover.getType() == Material.AIR || leftover.getAmount() <= 0) {
                inventory.setItem(slot, null);
            } else {
                inventory.setItem(slot, leftover);
            }
        }

        if (state.remaining == remainingBefore) {
            return stack.clone();
        }

        blockStateMeta.setBlockState(container);
        single.setItemMeta(blockStateMeta);
        return single;
    }

    private static boolean isShulkerBox(Material material) {
        return material.name().endsWith("SHULKER_BOX");
    }

    private static final class ExtractionState {
        private final OrderItem orderItem;
        private final List<ItemStack> accepted;
        private int remaining;

        private ExtractionState(OrderItem orderItem, int remaining, List<ItemStack> accepted) {
            this.orderItem = orderItem;
            this.remaining = remaining;
            this.accepted = accepted;
        }
    }

    public record ExtractionResult(List<ItemStack> accepted, List<ItemStack> returned) {
    }
}
