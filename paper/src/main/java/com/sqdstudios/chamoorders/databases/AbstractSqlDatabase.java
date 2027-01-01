package com.sqdstudios.chamoorders.databases;

import com.google.gson.Gson;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.sqdlib.paper.util.LoggerUtil;
import com.sqdstudios.sqdlib.paper.util.SchedulerUtil;
import com.sqdstudios.sqdlib.util.log.LogType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NonNull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public abstract class AbstractSqlDatabase implements DatabaseManager {

    protected final Plugin plugin;
    protected final Gson gson = new Gson();
    private final OrderDataMapper orderDataMapper = new OrderDataMapper(gson);

    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ChamoOrders-Database");
        thread.setDaemon(true);
        return thread;
    });

    private volatile HikariDataSource dataSource;

    protected AbstractSqlDatabase(Plugin plugin) {
        this.plugin = plugin;
    }

    protected abstract void configure(HikariConfig config);

    @Override
    public void connect() {
        HikariConfig config = new HikariConfig();
        configure(config);
        config.setInitializationFailTimeout(-1);
        this.dataSource = new HikariDataSource(config);

        databaseExecutor.execute(() -> {
            initializeSchema();
            LoggerUtil.log(LogType.INFO, "Successfully connected to the database");
        });
    }

    private void initializeSchema() {
        HikariDataSource dataSource = this.dataSource;
        if (dataSource == null) {
            return;
        }
        try (Connection connection = dataSource.getConnection()) {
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

            execute(connection, """
                    CREATE TABLE IF NOT EXISTS order_pending_items (
                        order_uuid VARCHAR(36) NOT NULL,
                        batch_seq INT NOT NULL,
                        item_data LONGTEXT NOT NULL,
                        PRIMARY KEY (order_uuid, batch_seq)
                    )""");

            if (!hasIndexOn(connection, "current_orders", "player_uuid")) {
                executeQuietly(connection,
                        "CREATE INDEX idx_current_orders_player ON current_orders (player_uuid)");
            }
        } catch (SQLException exception) {
            LoggerUtil.log(LogType.WARNING, "Could not create the orders table: " + exception);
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
        HikariDataSource dataSource = this.dataSource;
        this.dataSource = null;
        if (dataSource != null) {
            dataSource.close();
        }
    }

    private static final String SELECT_COLUMNS = "SELECT player_uuid, price_per_item, amount, delivered, "
            + "collected, material, enchantments, pending_items, order_uuid FROM current_orders";

    private static final String PENDING_SELECT_ALL =
            "SELECT order_uuid, item_data FROM order_pending_items ORDER BY order_uuid, batch_seq";

    @Override
    public @NonNull CompletableFuture<List<Order>> getAllOrders() {
        return loadOrdersAsync(() -> queryRawOrders(SELECT_COLUMNS, null, PENDING_SELECT_ALL));
    }

    private CompletableFuture<List<Order>> loadOrdersAsync(Supplier<List<OrderDataMapper.RawOrder>> query) {
        CompletableFuture<List<Order>> future = new CompletableFuture<>();
        databaseExecutor.execute(() -> {
            List<OrderDataMapper.RawOrder> rawOrders;
            try {
                rawOrders = query.get();
            } catch (RuntimeException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not load orders from the database: " + exception);
                future.complete(List.of());
                return;
            }

            try {
                SchedulerUtil.runSync(plugin, () -> {
                    try {
                        future.complete(orderDataMapper.buildOrders(rawOrders));
                    } catch (RuntimeException exception) {
                        LoggerUtil.log(LogType.WARNING, "Could not load orders from the database: " + exception);
                        future.complete(List.of());
                    }
                });
            } catch (RuntimeException exception) {
                future.completeExceptionally(exception);
            }
        });
        return future;
    }

    private List<OrderDataMapper.RawOrder> queryRawOrders(String orderQuery, UUID playerUuid, String pendingQuery) {
        List<OrderDataMapper.RawOrder> orders = new ArrayList<>();
        HikariDataSource dataSource = this.dataSource;
        if (dataSource == null) {
            return orders;
        }

        try (Connection connection = dataSource.getConnection()) {
            Map<String, List<String>> pendingByOrder = new HashMap<>();
            try (PreparedStatement statement = connection.prepareStatement(pendingQuery)) {
                if (playerUuid != null) {
                    statement.setString(1, playerUuid.toString());
                }
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        pendingByOrder
                                .computeIfAbsent(resultSet.getString(1), ignored -> new ArrayList<>())
                                .add(resultSet.getString(2));
                    }
                }
            } catch (SQLException exception) {
                LoggerUtil.log(LogType.WARNING, "Could not load pending order items from the database: " + exception);
            }

            try (PreparedStatement statement = connection.prepareStatement(orderQuery)) {
                if (playerUuid != null) {
                    statement.setString(1, playerUuid.toString());
                }
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        try {
                            String orderUuid = resultSet.getString("order_uuid");
                            orders.add(new OrderDataMapper.RawOrder(
                                    resultSet.getString("material"),
                                    resultSet.getString("enchantments"),
                                    resultSet.getDouble("price_per_item"),
                                    resultSet.getInt("amount"),
                                    resultSet.getInt("delivered"),
                                    resultSet.getInt("collected"),
                                    resultSet.getString("player_uuid"),
                                    orderUuid,
                                    pendingByOrder.getOrDefault(orderUuid, List.of()),
                                    resultSet.getString("pending_items")
                            ));
                        } catch (RuntimeException exception) {
                            LoggerUtil.log(LogType.WARNING, "Could not read an order from the database: " + exception);
                        }
                    }
                }
            }
        } catch (SQLException exception) {
            LoggerUtil.log(LogType.WARNING, "Could not load orders from the database: " + exception);
        }
        return orders;
    }

    private static void setOrderValues(PreparedStatement statement, OrderDataMapper.PreparedOrder order) throws SQLException {
        statement.setString(1, order.ownerUuid());
        statement.setDouble(2, order.pricePerItem());
        statement.setInt(3, order.amount());
        statement.setInt(4, order.delivered());
        statement.setInt(5, order.collected());
        statement.setString(6, order.material());
        statement.setString(7, order.enchantmentsJson());
    }

    @Override
    public @NonNull CompletableFuture<Void> addOrder(@NonNull Order order) {
        OrderDataMapper.PreparedOrder prepared = orderDataMapper.prepareOrder(order);
        return CompletableFuture.runAsync(() -> executeTransaction(
                "Could not save an order to the database", connection -> {
                    try (PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO current_orders
                                (player_uuid, price_per_item, amount, delivered, collected, material, enchantments, pending_items, order_uuid)
                            VALUES (?, ?, ?, ?, ?, ?, ?, NULL, ?)
                            """)) {
                        setOrderValues(statement, prepared);
                        statement.setString(8, prepared.orderUuid());
                        statement.executeUpdate();
                    }
                    replacePendingRows(connection, prepared.orderUuid(), prepared.encodedPending());
                }), databaseExecutor);
    }

    @Override
    public @NonNull CompletableFuture<Void> updateOrderProgress(@NonNull Order order) {
        String encodedPending = orderDataMapper.encodeItems(order.pendingItems());
        String orderUuid = order.orderUuid().toString();
        int delivered = order.delivered();
        int collected = order.collected();
        return CompletableFuture.runAsync(() -> executeTransaction(
                "Could not update an order in the database", connection -> {
                    updateProgressColumns(connection, orderUuid, delivered, collected);
                    replacePendingRows(connection, orderUuid, encodedPending);
                }), databaseExecutor);
    }

    @Override
    public @NonNull CompletableFuture<Void> appendOrderProgress(@NonNull Order order,
                                                               @NonNull List<@NonNull ItemStack> addedItems) {
        String encodedAddedItems = orderDataMapper.encodeItems(addedItems);
        String orderUuid = order.orderUuid().toString();
        int delivered = order.delivered();
        int collected = order.collected();
        return CompletableFuture.runAsync(() -> executeTransaction(
                "Could not update an order in the database", connection -> {
                    updateProgressColumns(connection, orderUuid, delivered, collected);
                    if (encodedAddedItems.isBlank()) {
                        return;
                    }

                    int nextBatch = 0;
                    try (PreparedStatement select = connection.prepareStatement(
                            "SELECT COALESCE(MAX(batch_seq), -1) + 1 FROM order_pending_items WHERE order_uuid = ?")) {
                        select.setString(1, orderUuid);
                        try (ResultSet resultSet = select.executeQuery()) {
                            if (resultSet.next()) {
                                nextBatch = resultSet.getInt(1);
                            }
                        }
                    }

                    try (PreparedStatement insert = connection.prepareStatement(
                            "INSERT INTO order_pending_items (order_uuid, batch_seq, item_data) VALUES (?, ?, ?)")) {
                        insert.setString(1, orderUuid);
                        insert.setInt(2, nextBatch);
                        insert.setString(3, encodedAddedItems);
                        insert.executeUpdate();
                    }
                }), databaseExecutor);
    }

    private static void updateProgressColumns(Connection connection, String orderUuid,
                                              int delivered, int collected) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE current_orders
                SET delivered = ?, collected = ?, pending_items = NULL
                WHERE order_uuid = ?
                """)) {
            statement.setInt(1, delivered);
            statement.setInt(2, collected);
            statement.setString(3, orderUuid);
            statement.executeUpdate();
        }
    }

    private static void replacePendingRows(Connection connection, String orderUuid,
                                           String encodedPending) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement(
                "DELETE FROM order_pending_items WHERE order_uuid = ?")) {
            delete.setString(1, orderUuid);
            delete.executeUpdate();
        }
        if (encodedPending == null || encodedPending.isBlank()) {
            return;
        }
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO order_pending_items (order_uuid, batch_seq, item_data) VALUES (?, 0, ?)")) {
            insert.setString(1, orderUuid);
            insert.setString(2, encodedPending);
            insert.executeUpdate();
        }
    }

    @Override
    public @NonNull CompletableFuture<Void> removeOrder(@NonNull Order order) {
        String orderUuid = order.orderUuid().toString();
        return CompletableFuture.runAsync(() -> executeTransaction(
                "Could not remove an order from the database", connection -> {
                    try (PreparedStatement deletePending = connection.prepareStatement(
                            "DELETE FROM order_pending_items WHERE order_uuid = ?")) {
                        deletePending.setString(1, orderUuid);
                        deletePending.executeUpdate();
                    }
                    try (PreparedStatement deleteOrder = connection.prepareStatement(
                            "DELETE FROM current_orders WHERE order_uuid = ?")) {
                        deleteOrder.setString(1, orderUuid);
                        deleteOrder.executeUpdate();
                    }
                }), databaseExecutor);
    }

    @FunctionalInterface
    private interface SqlWork {
        void run(Connection connection) throws SQLException;
    }

    private void executeTransaction(String warningMessage, SqlWork work) {
        HikariDataSource connectionPool = this.dataSource;
        if (connectionPool == null) {
            LoggerUtil.log(LogType.WARNING, warningMessage + ": database is not connected");
            return;
        }

        try (Connection connection = connectionPool.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            boolean committed = false;
            try {
                work.run(connection);
                connection.commit();
                committed = true;
            } finally {
                if (!committed) {
                    try {
                        connection.rollback();
                    } catch (SQLException ignored) {
                        // Preserve the original failure.
                    }
                }
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException exception) {
            LoggerUtil.log(LogType.WARNING, warningMessage + ": " + exception);
        }
    }
}
