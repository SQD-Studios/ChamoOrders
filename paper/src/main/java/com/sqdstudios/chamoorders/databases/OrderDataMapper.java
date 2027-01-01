package com.sqdstudios.chamoorders.databases;

import com.google.gson.Gson;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.api.model.OrderItem;
import com.sqdstudios.sqdlib.paper.util.LoggerUtil;
import com.sqdstudios.sqdlib.util.log.LogType;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class OrderDataMapper {

    private final Gson gson;

    OrderDataMapper(Gson gson) {
        this.gson = gson;
    }

    record RawOrder(
            String material,
            String enchantmentsJson,
            double pricePerItem,
            int amount,
            int delivered,
            int collected,
            String ownerUuid,
            String orderUuid,
            List<String> pendingBatches,
            String legacyPendingItems
    ) {
    }

    record PreparedOrder(
            String ownerUuid,
            double pricePerItem,
            int amount,
            int delivered,
            int collected,
            String material,
            String enchantmentsJson,
            String encodedPending,
            String orderUuid
    ) {
    }

    List<Order> buildOrders(List<RawOrder> rawOrders) {
        if (rawOrders.isEmpty()) {
            return List.of();
        }

        List<Order> orders = new ArrayList<>(rawOrders.size());
        Map<UUID, OfflinePlayer> owners = new HashMap<>();
        Map<String, OrderItem> orderItems = new HashMap<>();

        for (RawOrder raw : rawOrders) {
            try {
                String itemKey = raw.material() + '\u0000' + raw.enchantmentsJson();
                OrderItem orderItem = orderItems.get(itemKey);
                if (orderItem == null) {
                    orderItem = new OrderItem(
                            Material.valueOf(raw.material()),
                            readEnchantments(raw.enchantmentsJson())
                    );
                    orderItems.put(itemKey, orderItem);
                }

                OfflinePlayer owner = owners.computeIfAbsent(
                        UUID.fromString(raw.ownerUuid()),
                        Bukkit::getOfflinePlayer
                );
                List<ItemStack> pendingItems = readPendingItems(raw.pendingBatches(), raw.legacyPendingItems());

                orders.add(new Order(
                        orderItem,
                        raw.pricePerItem(),
                        raw.amount(),
                        raw.delivered(),
                        raw.collected(),
                        owner,
                        UUID.fromString(raw.orderUuid()),
                        pendingItems
                ));
            } catch (RuntimeException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not read an order from the database: " + exception);
            }
        }
        return orders;
    }

    PreparedOrder prepareOrder(Order order) {
        Map<String, Integer> plainEnchantments = new HashMap<>();
        order.orderItem().enchantments().forEach((enchantment, level) -> plainEnchantments.put(
                enchantment.getKey().asString(),
                level
        ));

        return new PreparedOrder(
                order.owner().getUniqueId().toString(),
                order.pricePerItem(),
                order.amount(),
                order.delivered(),
                order.collected(),
                order.orderItem().material().name(),
                gson.toJson(plainEnchantments),
                encodeItems(order.pendingItems()),
                order.orderUuid().toString()
        );
    }

    String encodeItems(List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        byte[] bytes = ItemStack.serializeItemsAsBytes(items);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private Map<Enchantment, Integer> readEnchantments(String enchantmentsJson) {
        Map<String, Integer> raw = gson.fromJson(
                enchantmentsJson,
                OrderItem.getGsonEnchantmentType()
        );
        Map<Enchantment, Integer> enchantments = new HashMap<>();
        if (raw != null) {
            raw.forEach((key, value) -> {
                Enchantment enchantment = RegistryAccess.registryAccess()
                        .getRegistry(RegistryKey.ENCHANTMENT)
                        .get(Key.key(key));
                if (enchantment != null) {
                    enchantments.put(enchantment, value);
                }
            });
        }
        return enchantments;
    }

    private List<ItemStack> readPendingItems(List<String> batches, String legacyEncoded) {
        if ((batches == null || batches.isEmpty()) && (legacyEncoded == null || legacyEncoded.isBlank())) {
            return List.of();
        }

        List<ItemStack> items = new ArrayList<>();
        if (batches != null && !batches.isEmpty()) {
            for (String batch : batches) {
                decodePendingBatch(batch, items);
            }
        } else {
            decodePendingBatch(legacyEncoded, items);
        }
        return items;
    }

    private void decodePendingBatch(String encoded, List<ItemStack> into) {
        if (encoded == null || encoded.isBlank()) {
            return;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(bytes);
            if (items != null) {
                for (ItemStack item : items) {
                    if (item != null) {
                        into.add(item);
                    }
                }
            }
        } catch (RuntimeException exception) {
            LoggerUtil.log(LogType.WARNING, "Could not read pending items from the database: " + exception);
        }
    }
}
