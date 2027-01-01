package com.sqdstudios.chamoorders.databases;

import com.google.gson.Gson;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.api.model.OrderItem;
import com.sqdstudios.sqdlib.paper.util.LoggerUtil;
import com.sqdstudios.sqdlib.util.log.LogType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NonNull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public abstract class AbstractSqlDatabase implements DatabaseManager {

    protected final Plugin plugin;
    protected final Gson gson = new Gson();

    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ChamoOrders-Database");
        thread.setDaemon(true);
        return thread;
    });

    private HikariDataSource dataSource;

    protected AbstractSqlDatabase(Plugin plugin) {
        this.plugin = plugin;
    }

    protected abstract void configure(HikariConfig config);

    @Override
    public void connect() {
        HikariConfig config = new HikariConfig();
        configure(config);

        this.dataSource = new HikariDataSource(config);
        initializeSchema();

        LoggerUtil.log(LogType.INFO, "Successfully connected to the database");
    }

    private void initializeSchema() {
        try (Connection connection = dataSource.getConnection()) {
            boolean existed = tableExists(connection, "current_orders");

            execute(connection, """
                    CREATE TABLE IF NOT EXISTS current_orders (
                        player_uuid VARCHAR(36) NOT NULL,
                        price_per_item DOUBLE NOT NULL,
                        amount INT NOT NULL,
                        delivered INT NOT NULL,
                        collected INT NOT NULL DEFAULT 0,
                        material TEXT NOT NULL,
                        enchantments TEXT NOT NULL,
                        pending_items LONGTEXT,
                        order_uuid VARCHAR(36) NOT NULL PRIMARY KEY
                    )""");

            if (existed) {
                // Migrate databases created by older versions of the plugin.
                executeQuietly(connection,
                        "ALTER TABLE current_orders ADD COLUMN collected INT NOT NULL DEFAULT 0");
                executeQuietly(connection,
                        "ALTER TABLE current_orders ADD COLUMN pending_items LONGTEXT");

                if (!hasPrimaryKey(connection, "current_orders")
                        && !hasIndexOn(connection, "current_orders", "order_uuid")) {
                    try {
                        execute(connection, "ALTER TABLE current_orders ADD PRIMARY KEY (order_uuid)");
                    } catch (SQLException ignored) {
                        // Duplicate rows or a database that does not support it; a plain index still helps.
                        executeQuietly(connection,
                                "CREATE INDEX idx_current_orders_order ON current_orders (order_uuid)");
                    }
                }
            }

            if (!hasIndexOn(connection, "current_orders", "player_uuid")) {
                executeQuietly(connection,
                        "CREATE INDEX idx_current_orders_player ON current_orders (player_uuid)");
            }
        } catch (SQLException exception) {
            LoggerUtil.log(LogType.WARNING, "Could not create the orders table: " + exception);
        }
    }

    private static boolean tableExists(Connection connection, String table) {
        try (ResultSet tables = connection.getMetaData().getTables(
                connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            return tables.next();
        } catch (SQLException ignored) {
            return false;
        }
    }

    private static boolean hasPrimaryKey(Connection connection, String table) {
        try (ResultSet keys = connection.getMetaData().getPrimaryKeys(
                connection.getCatalog(), null, table)) {
            return keys.next();
        } catch (SQLException ignored) {
            return false;
        }
    }

    private static boolean hasIndexOn(Connection connection, String table, String column) {
        try (ResultSet indexes = connection.getMetaData().getIndexInfo(
                connection.getCatalog(), null, table, false, false)) {
            while (indexes.next()) {
                if (column.equalsIgnoreCase(indexes.getString("COLUMN_NAME"))) {
                    return true;
                }
            }
            return false;
        } catch (SQLException ignored) {
            return false;
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void executeQuietly(Connection connection, String sql) {
        try {
            execute(connection, sql);
        } catch (SQLException ignored) {
            // Already exists / not supported.
        }
    }

    @Override
    public void disconnect() {
        databaseExecutor.shutdown();
        try {
            if (!databaseExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                databaseExecutor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            databaseExecutor.shutdownNow();
        }
        if (dataSource != null) {
            dataSource.close();
        }
    }

    private static final String SELECT_COLUMNS = "SELECT player_uuid, price_per_item, amount, delivered, "
            + "collected, material, enchantments, pending_items, order_uuid FROM current_orders";

    @Override
    public @NonNull CompletableFuture<List<Order>> getAllOrders() {
        return CompletableFuture.supplyAsync(() -> queryOrders(
                SELECT_COLUMNS,
                null
        ), databaseExecutor);
    }

    @Override
    public @NonNull CompletableFuture<List<Order>> getPlayerOrders(@NonNull OfflinePlayer offlinePlayer) {
        return CompletableFuture.supplyAsync(() -> queryOrders(
                SELECT_COLUMNS + " WHERE player_uuid = ?",
                offlinePlayer.getUniqueId()
        ), databaseExecutor);
    }

    private List<Order> queryOrders(String query, UUID playerUuid) {
        List<Order> orders = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(query)) {
            if (playerUuid != null) {
                statement.setString(1, playerUuid.toString());
            }

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    try {
                        orders.add(readOrder(resultSet));
                    } catch (RuntimeException exception) {
                        LoggerUtil.log(LogType.WARNING, "Could not read an order from the database: " + exception);
                    }
                }
            }
        } catch (SQLException exception) {
            LoggerUtil.log(LogType.WARNING, "Could not load orders from the database: " + exception);
        }
        return orders;
    }

    private Order readOrder(ResultSet resultSet) throws SQLException {
        Map<String, Integer> raw = gson.fromJson(
                resultSet.getString("enchantments"),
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

        return new Order(
                new OrderItem(Material.valueOf(resultSet.getString("material")), enchantments),
                resultSet.getDouble("price_per_item"),
                resultSet.getInt("amount"),
                resultSet.getInt("delivered"),
                resultSet.getInt("collected"),
                Bukkit.getOfflinePlayer(UUID.fromString(resultSet.getString("player_uuid"))),
                UUID.fromString(resultSet.getString("order_uuid")),
                readPendingItems(resultSet.getString("pending_items"))
        );
    }

    private List<ItemStack> readPendingItems(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return List.of();
        }

        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(bytes);
            if (items == null || items.length == 0) {
                return List.of();
            }
            return new ArrayList<>(Arrays.asList(items));
        } catch (RuntimeException exception) {
            LoggerUtil.log(LogType.WARNING, "Could not read pending items from the database: " + exception);
            return List.of();
        }
    }

    private String encodePendingItems(Order order) {
        List<ItemStack> items = order.pendingItems();
        if (items.isEmpty()) {
            return "";
        }
        byte[] bytes = ItemStack.serializeItemsAsBytes(items);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Override
    public @NonNull CompletableFuture<Void> addOrder(@NonNull Order order) {
        return CompletableFuture.runAsync(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         INSERT INTO current_orders
                             (player_uuid, price_per_item, amount, delivered, collected, material, enchantments, pending_items, order_uuid)
                         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                         """)) {
                setOrderValues(statement, order);
                statement.setString(9, order.orderUuid().toString());
                statement.executeUpdate();
            } catch (SQLException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not save an order to the database: " + exception);
            }
        }, databaseExecutor);
    }

    @Override
    public @NonNull CompletableFuture<Void> updateOrder(@NonNull Order order) {
        return CompletableFuture.runAsync(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         UPDATE current_orders
                         SET player_uuid = ?, price_per_item = ?, amount = ?, delivered = ?, collected = ?, material = ?, enchantments = ?, pending_items = ?
                         WHERE order_uuid = ?
                         """)) {
                setOrderValues(statement, order);
                statement.setString(9, order.orderUuid().toString());
                statement.executeUpdate();
            } catch (SQLException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not update an order in the database: " + exception);
            }
        }, databaseExecutor);
    }

    @Override
    public @NonNull CompletableFuture<Void> updateOrderProgress(@NonNull Order order) {
        return CompletableFuture.runAsync(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         UPDATE current_orders
                         SET delivered = ?, collected = ?, pending_items = ?
                         WHERE order_uuid = ?
                         """)) {
                statement.setInt(1, order.delivered());
                statement.setInt(2, order.collected());
                statement.setString(3, encodePendingItems(order));
                statement.setString(4, order.orderUuid().toString());
                statement.executeUpdate();
            } catch (SQLException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not update an order in the database: " + exception);
            }
        }, databaseExecutor);
    }

    private void setOrderValues(PreparedStatement statement, Order order) throws SQLException {
        statement.setString(1, order.owner().getUniqueId().toString());
        statement.setDouble(2, order.pricePerItem());
        statement.setInt(3, order.amount());
        statement.setInt(4, order.delivered());
        statement.setInt(5, order.collected());
        statement.setString(6, order.orderItem().material().name());

        Map<String, Integer> plainEnchantments = new HashMap<>();
        order.orderItem().enchantments().forEach((enchantment, level) -> plainEnchantments.put(
                enchantment.getKey().asString(),
                level
        ));
        statement.setString(7, gson.toJson(plainEnchantments));
        statement.setString(8, encodePendingItems(order));
    }

    @Override
    public @NonNull CompletableFuture<Void> removeOrder(@NonNull Order order) {
        return CompletableFuture.runAsync(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "DELETE FROM current_orders WHERE order_uuid = ?"
                 )) {
                statement.setString(1, order.orderUuid().toString());
                statement.executeUpdate();
            } catch (SQLException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not remove an order from the database: " + exception);
            }
        }, databaseExecutor);
    }
}
