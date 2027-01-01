package com.sqdstudios.chamoorders.orders;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class ItemRules {

    private static volatile Snapshot snapshot;

    private ItemRules() {
    }

    public static void invalidate() {
        snapshot = null;
    }

    public static boolean isMaterialAllowed(Plugin plugin, Material material) {
        return snapshot(plugin).isMaterialAllowed(material);
    }

    public static boolean isEnchantmentAllowed(Plugin plugin, Enchantment enchantment) {
        return snapshot(plugin).isEnchantmentAllowed(enchantment);
    }

    public static int getMaxEnchantments(Plugin plugin) {
        return snapshot(plugin).maxEnchants();
    }

    public static boolean areEnchantmentsAllowed(Plugin plugin, Map<Enchantment, Integer> enchantments) {
        Snapshot current = snapshot(plugin);
        int maxEnchants = current.maxEnchants();
        if (maxEnchants >= 0 && enchantments.size() > maxEnchants) {
            return false;
        }
        for (Enchantment enchantment : enchantments.keySet()) {
            if (!current.isEnchantmentAllowed(enchantment)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns all materials that are currently allowed to be ordered, sorted by name.
     * The list is computed once per config reload instead of scanning every material per GUI open.
     */
    public static List<Material> getAllowedMaterials(Plugin plugin) {
        return snapshot(plugin).allowedMaterials();
    }

    public static boolean isListWhitelist(Plugin plugin, String path) {
        FileConfiguration config = plugin.getConfig();
        return config.getString(path + ".type", "blacklist").equalsIgnoreCase("whitelist");
    }

    public static List<String> getConfiguredList(Plugin plugin, String path) {
        return plugin.getConfig().getStringList(path + ".list").stream()
                .filter(entry -> entry != null && !entry.isBlank() && !entry.equals("-"))
                .map(String::trim)
                .toList();
    }

    private static Snapshot snapshot(Plugin plugin) {
        Snapshot current = snapshot;
        if (current != null) {
            return current;
        }
        synchronized (ItemRules.class) {
            if (snapshot == null) {
                snapshot = Snapshot.load(plugin);
            }
            return snapshot;
        }
    }

    private static Set<String> readEntries(Plugin plugin, String path) {
        Set<String> entries = new HashSet<>();
        for (String entry : getConfiguredList(plugin, path)) {
            entries.add(entry.toLowerCase(Locale.ROOT));
        }
        return entries;
    }

    private record Snapshot(
            Set<String> materialEntries,
            boolean materialWhitelist,
            Set<String> enchantmentEntries,
            boolean enchantmentWhitelist,
            int maxEnchants,
            List<Material> allowedMaterials
    ) {

        private static Snapshot load(Plugin plugin) {
            Set<String> materialEntries = readEntries(plugin, "orders.items");
            boolean materialWhitelist = isListWhitelist(plugin, "orders.items");
            Set<String> enchantmentEntries = readEntries(plugin, "orders.items.enchants");
            boolean enchantmentWhitelist = isListWhitelist(plugin, "orders.items.enchants");
            int maxEnchants = plugin.getConfig().getInt("orders.items.enchants.max-enchants", -1);

            Snapshot rules = new Snapshot(
                    materialEntries,
                    materialWhitelist,
                    enchantmentEntries,
                    enchantmentWhitelist,
                    maxEnchants,
                    List.of()
            );

            List<Material> materials = new ArrayList<>();
            Arrays.stream(Material.values())
                    .filter(material -> material != Material.AIR)
                    .filter(material -> !material.isLegacy())
                    .filter(Material::isItem)
                    .filter(rules::isMaterialAllowed)
                    .forEach(materials::add);
            materials.sort((first, second) -> first.name().compareToIgnoreCase(second.name()));

            return new Snapshot(
                    materialEntries,
                    materialWhitelist,
                    enchantmentEntries,
                    enchantmentWhitelist,
                    maxEnchants,
                    List.copyOf(materials)
            );
        }

        private boolean isMaterialAllowed(Material material) {
            List<String> candidates = List.of(
                    material.name(),
                    material.getKey().asString(),
                    material.getKey().getKey()
            );
            return matches(materialWhitelist, materialEntries, candidates);
        }

        private boolean isEnchantmentAllowed(Enchantment enchantment) {
            List<String> candidates = List.of(
                    enchantment.getKey().asString(),
                    enchantment.getKey().getKey()
            );
            return matches(enchantmentWhitelist, enchantmentEntries, candidates);
        }

        private static boolean matches(boolean whitelist, Set<String> entries, List<String> candidates) {
            boolean listed = false;
            for (String candidate : candidates) {
                if (candidate != null && !candidate.isBlank()
                        && entries.contains(candidate.toLowerCase(Locale.ROOT))) {
                    listed = true;
                    break;
                }
            }
            return whitelist == listed;
        }
    }
}
