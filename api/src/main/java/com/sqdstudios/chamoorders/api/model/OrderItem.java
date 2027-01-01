package com.sqdstudios.chamoorders.api.model;

import com.google.gson.reflect.TypeToken;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public record OrderItem(
        Material material,
        Map<Enchantment, Integer> enchantments
) {

    private static final Type gsonType = new TypeToken<Map<String, Integer>>() {
    }.getType();

    public ItemStack getItem(Plugin plugin, Order order) {
        String sName = plugin.getConfig().getString("inventory.order-items.name");
        ItemStack item = new ItemStack(material);

        if (sName != null) {
            sName = sName.replace("%price%", String.valueOf(order.pricePerItem()));
            sName = sName.replace("%amount%", String.valueOf(order.amount()));
            sName = sName.replace("%delivered%", String.valueOf(order.delivered()));
            sName = sName.replace("%material%", MiniMessage.miniMessage().serialize(Component.translatable(item)));
            sName = sName.replace("%enchantments%", enchantments.toString());
        }

        List<String> lore = plugin.getConfig().getStringList("inventory.order-items.lore");


        Component name = sName != null ? MiniMessage.miniMessage().deserialize(sName) : Component.translatable(item);

        ItemMeta meta = item.getItemMeta();

        StringBuilder enchantments = new StringBuilder();

        for (Enchantment e : this.enchantments.keySet()) {
            item.addEnchantment(e, this.enchantments.get(e));

            enchantments.append(MiniMessage.miniMessage().serialize(Component.translatable(e))).append("<br>");
        }

        meta.lore(lore.stream()
                .map(i -> {
                    i = i.replace("%price%", String.valueOf(order.pricePerItem()));
                    i = i.replace("%amount%", String.valueOf(order.amount()));
                    i = i.replace("%delivered%", String.valueOf(order.delivered()));
                    i = i.replace("%material%", MiniMessage.miniMessage().serialize(Component.translatable(item)));
                    i = i.replace("%enchantments%", enchantments.toString());
                    return MiniMessage.miniMessage().deserialize(i);
                })
                .toList()
        );
        meta.displayName(name);

        item.setItemMeta(meta);
        return item;
    }

    public boolean searchMaterial(@NotNull String search) {
        return search.toUpperCase().contains(MiniMessage.miniMessage().serialize(ItemStack.of(material).displayName()).toUpperCase());
    }

    public boolean canItemStackBeUsed(@Nullable ItemStack item) {
        if (item == null) {
            return false;
        }

        Map<Enchantment, Integer> es = new HashMap<>();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            for (Enchantment e : meta.getEnchants().keySet()) {
                es.put(e, meta.getEnchants().get(e));
            }
        }

        return es == enchantments && item.getType() == material;
    }

    @ApiStatus.Internal
    public static Type getGsonEnchantmentType() {
        return gsonType;
    }
}