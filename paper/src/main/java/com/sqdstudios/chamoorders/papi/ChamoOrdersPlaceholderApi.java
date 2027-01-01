package com.sqdstudios.chamoorders.papi;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.orders.OrderManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * PlaceholderAPI expansion for ChamoOrders.
 */
public final class ChamoOrdersPlaceholderApi extends PlaceholderExpansion {

    private final ChamoOrdersPlugin plugin;

    public ChamoOrdersPlaceholderApi(ChamoOrdersPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "chamoorders";
    }

    @Override
    public @NotNull String getAuthor() {
        return "SQD Studios";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }


    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onPlaceholderRequest(Player player, @NotNull String params) {
        if (player == null) {
            return null;
        }

        OrderManager orderManager = plugin.getOrderManager();

        return switch (params.toLowerCase(Locale.ROOT)) {
            case "orders", "order_count", "player_orders" ->
                    String.valueOf(orderManager.countPlayerOrders(player));
            case "max_orders" ->
                    OrderManager.formatMaxOrders(OrderManager.resolveMaxOrders(plugin, player));
            case "active_orders" ->
                    String.valueOf(orderManager.countActiveOrders());
            default -> null;
        };
    }
}
