package com.sqdstudios.chamoorders.api.model;

import com.google.gson.reflect.TypeToken;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.*;

public record OrderItem(
        Material material,
        Map<Enchantment, Integer> enchantments
) {

    private static final Type gsonType = new TypeToken<Map<String, Integer>>() {
    }.getType();

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final Map<Material, String> MATERIAL_DISPLAY_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Material, String> MATERIAL_SEARCH_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static String cachedMaterialDisplayName(Material material) {
        return MATERIAL_DISPLAY_CACHE.computeIfAbsent(material,
                key -> MINI_MESSAGE.serialize(Component.translatable(key)));
    }

    private static String cachedMaterialSearchName(Material material) {
        return MATERIAL_SEARCH_CACHE.computeIfAbsent(material, key -> {
            String materialName = key.name().toLowerCase(Locale.ROOT);
            String prettyName = materialName.replace('_', ' ');
            String displayName = PlainTextComponentSerializer.plainText()
                    .serialize(Component.translatable(key))
                    .toLowerCase(Locale.ROOT);
            return materialName + "\n" + prettyName + "\n" + displayName;
        });
    }

    public OrderItem {
        enchantments = enchantments == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(enchantments));
    }

    public @NotNull ItemStack createItemStack(int amount) {
        int stackAmount = Math.max(1, Math.min(amount, material.getMaxStackSize()));
        ItemStack item = new ItemStack(material, stackAmount);
        enchantments.forEach(item::addUnsafeEnchantment);
        return item;
    }

    public @NotNull List<ItemStack> createItemStacks(int amount) {
        if (amount <= 0) {
            return List.of();
        }

        java.util.List<ItemStack> items = new java.util.ArrayList<>();
        int maxStackSize = Math.max(1, material.getMaxStackSize());
        int remaining = amount;
        while (remaining > 0) {
            int stackAmount = Math.min(maxStackSize, remaining);
            items.add(createItemStack(stackAmount));
            remaining -= stackAmount;
        }
        return items;
    }

    public ItemStack getItem(Plugin plugin, Order order) {
        String configuredName = plugin.getConfig().getString("inventory.order-items.name", "%material%");
        List<String> configuredLore = plugin.getConfig().getStringList("inventory.order-items.lore");
        return getItem(order, configuredName, configuredLore);
    }

    /**
     * Renders the display item using a pre-cached name/lore template so the config
     * does not have to be re-read for every item on every GUI refresh.
     */
    public ItemStack getItem(Order order, String configuredName, List<String> configuredLore) {
        ItemStack item = createItemStack(1);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        Map<String, String> placeholders = buildPlaceholders(order);
        String nameTemplate = configuredName == null ? "%material%" : configuredName;
        List<String> loreTemplate = configuredLore == null ? List.of() : configuredLore;

        Component name = MINI_MESSAGE.deserialize(replacePlaceholders(nameTemplate, placeholders));

        meta.displayName(name);
        meta.lore(loreTemplate.stream()
                .filter(Objects::nonNull)
                .map(line -> MINI_MESSAGE.deserialize(replacePlaceholders(line, placeholders)))
                .toList());
        item.setItemMeta(meta);
        return item;
    }

    private Map<String, String> buildPlaceholders(Order order) {
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("price", String.valueOf(order.pricePerItem()));
        placeholders.put("amount", String.valueOf(order.amount()));
        placeholders.put("delivered", String.valueOf(order.delivered()));
        placeholders.put("collected", String.valueOf(order.collected()));
        placeholders.put("remaining", String.valueOf(order.remaining()));
        placeholders.put("material", materialDisplayName());
        placeholders.put("enchantments", miniMessageEnchantments());
        placeholders.put("buyer", order.owner().getName() == null ? "Unknown" : order.owner().getName());
        return placeholders;
    }

    private String materialDisplayName() {
        return cachedMaterialDisplayName(material);
    }

    private String miniMessageEnchantments() {
        if (enchantments.isEmpty()) {
            return "";
        }

        List<Component> parts = enchantments.entrySet().stream()
                .map(entry -> (Component) entry.getKey().displayName(entry.getValue()))
                .toList();

        return MINI_MESSAGE.serialize(Component.join(JoinConfiguration.commas(true), parts));
    }

    private static String replacePlaceholders(String text, Map<String, String> placeholders) {
        String result = text;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            result = result.replace("%" + entry.getKey() + "%", entry.getValue());
        }
        return result;
    }

    public boolean searchMaterial(@NotNull String search) {
        if (search.isBlank()) {
            return true;
        }

        String query = search.toLowerCase(Locale.ROOT).trim();
        return cachedMaterialSearchName(material).contains(query);
    }

    public boolean canItemStackBeUsed(@Nullable ItemStack item) {
        if (item == null || item.getType() != material) {
            return false;
        }

        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getEnchants().equals(enchantments);
    }

    @ApiStatus.Internal
    public static Type getGsonEnchantmentType() {
        return gsonType;
    }
}
