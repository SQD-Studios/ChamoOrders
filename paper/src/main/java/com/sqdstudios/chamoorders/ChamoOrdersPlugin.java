package com.sqdstudios.chamoorders;

import com.sqdstudios.chamoorders.api.ChamoOrdersApi;
import com.sqdstudios.chamoorders.api.model.Order;
import com.sqdstudios.chamoorders.commands.AdminCommandBrigadier;
import com.sqdstudios.chamoorders.commands.OrderCommandBrigadier;
import com.sqdstudios.chamoorders.databases.DatabaseManager;
import com.sqdstudios.chamoorders.databases.MySqlDatabase;
import com.sqdstudios.chamoorders.databases.SqliteDatabase;
import com.sqdstudios.chamoorders.inventory.config.CustomSlotTypes;
import com.sqdstudios.chamoorders.orders.ItemRules;
import com.sqdstudios.chamoorders.orders.OrderManager;
import com.sqdstudios.chamoorders.papi.ChamoOrdersPlaceholderApi;
import com.sqdstudios.sqdlib.paper.chamogui.config.GuiSlot;
import com.sqdstudios.sqdlib.paper.chamogui.listener.GuiListener;
import com.sqdstudios.sqdlib.paper.econ.EconomyUtil;
import com.sqdstudios.sqdlib.paper.util.ConfigUtil;
import com.sqdstudios.sqdlib.paper.util.DebugLogger;
import com.sqdstudios.sqdlib.paper.util.LanguageUtil;
import com.sqdstudios.sqdlib.paper.util.LoggerUtil;
import com.sqdstudios.sqdlib.util.log.LogType;
import dev.faststats.ErrorTracker;
import dev.faststats.FastStatsContext;
import dev.faststats.Metrics;
import dev.faststats.bukkit.FastStatsBukkit;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.NonNull;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;


public class ChamoOrdersPlugin extends JavaPlugin implements ChamoOrdersApi {

    private LanguageUtil languageUtil;
    private DatabaseManager databaseManager;
    private OrderManager orderManager;
    private final Map<String, YamlConfiguration> uiConfigs = new ConcurrentHashMap<>();
    private final Map<String, List<GuiSlot>> uiSlots = new ConcurrentHashMap<>();
    private volatile String orderItemNameTemplate = "%material%";
    private volatile List<String> orderItemLoreTemplate = List.of();


    public static final ErrorTracker ERROR_TRACKER = ErrorTracker.contextAware();

    private final FastStatsContext fastStats = FastStatsBukkit.builder(this)
            .token("5a479db4d8148ff3071847a38980ebe4")
            .errorTrackerService(ERROR_TRACKER)
            .metrics(Metrics.Factory::create)
            .build();

    @Override
    public void onEnable() {
        new LoggerUtil("<dark_purple>ChamoOrders</dark_purple>| ");
        // noinspection all
        new DebugLogger(this);

        fastStats.ready();

        ConfigUtil.loadOrAdapt(this, "config.yml");
        reloadConfig();
        init();
        loadOrderItemTemplate();
        OrderManager.clearCaches();
        ItemRules.invalidate();

        try {
            new EconomyUtil();
        } catch (
                Exception e) { // EconomyUtil throws an exception if it can't find the economy provider, so we want to disable the plugin if it happens
            LoggerUtil.log(LogType.SEVERE, "Failed to initialize the economy provider: " + e.getMessage());
            // noinspection all
            setEnabled(false);
            return;
        }

        if (!connectDatabase()) {
            // noinspection all
            setEnabled(false);
            return;
        }

        this.orderManager = new OrderManager(this, databaseManager);

        loadUiFiles();

        Bukkit.getServicesManager().register(ChamoOrdersApi.class, this, this, ServicePriority.Normal);

        registerCommands();

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ChamoOrdersPlaceholderApi(this).register();
        }

        registerListeners();

        LoggerUtil.log(LogType.INFO, "Finished enabling ChamoOrders");
    }

    private void loadUiFiles() {
        List<String> uiFiles = List.of(
                "ui/inv/orders.yml",
                "ui/inv/sellorders.yml",
                "ui/inv/yourorders.yml",
                "ui/inv/manageorder.yml",
                "ui/inv/deliver.yml",
                "ui/inv/admin.yml",
                "ui/dialog/search-dialog.yml"
        );
        for (String file : uiFiles) {
            uiConfigs.put(file, ConfigUtil.loadOrAdapt(this, file));
        }
    }

    public @NonNull YamlConfiguration getUiConfig(@NonNull String file) {
        YamlConfiguration cached = uiConfigs.get(file);
        if (cached != null) {
            return cached;
        }
        YamlConfiguration loaded = ConfigUtil.loadOrAdapt(this, file);
        uiConfigs.put(file, loaded);
        return loaded;
    }

    @Override
    public void reloadConfig() {
        super.reloadConfig();
        init();
        loadOrderItemTemplate();
        ItemRules.invalidate();
        OrderManager.clearCaches();
        uiConfigs.clear();
        uiSlots.clear();
        loadUiFiles();
    }

    public @NonNull List<GuiSlot> getUiSlots(@NonNull String file) {
        List<GuiSlot> cached = uiSlots.get(file);
        if (cached != null) {
            return cached;
        }
        List<GuiSlot> parsed = List.copyOf(CustomSlotTypes.parseSlots(
                getUiConfig(file).getConfigurationSection("slots")
        ));
        uiSlots.put(file, parsed);
        return parsed;
    }

    private void loadOrderItemTemplate() {
        orderItemNameTemplate = getConfig().getString("inventory.order-items.name", "%material%");
        orderItemLoreTemplate = getConfig().getStringList("inventory.order-items.lore").stream()
                .filter(Objects::nonNull)
                .toList();
    }

    public @NonNull ItemStack renderOrderItem(@NonNull Order order) {
        return order.orderItem().getItem(order, orderItemNameTemplate, orderItemLoreTemplate);
    }

    @Override
    public void onDisable() {
        OrderManager.clearCaches();
        if (databaseManager != null) {
            databaseManager.disconnect();
        }
        fastStats.shutdown();

        LoggerUtil.log(LogType.INFO, "Successfully shut down ChamoOrders");
    }

    public void registerListeners() {
        getServer().getPluginManager().registerEvents(new GuiListener(), this);
    }

    private void init() {
        languageUtil = new LanguageUtil(this);
    }

    public @NonNull LanguageUtil getLanguageUtil() {
        return languageUtil;
    }

    private void registerCommands() {
        this.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            AdminCommandBrigadier.register(event.registrar(), this);
            OrderCommandBrigadier.register(event.registrar(), this);
            LoggerUtil.log(LogType.INFO, "Successfully registered commands");
        });
    }

    public boolean connectDatabase() {
        try {
            switch (getConfig().getString("database.type", "sqlite").toLowerCase()) {
                case "mysql" -> this.databaseManager = new MySqlDatabase(this);
                default -> this.databaseManager = new SqliteDatabase(this);
            }
            databaseManager.connect();
            return true;
        } catch (Exception exception) {
            LoggerUtil.log(LogType.SEVERE, "Could not connect to the database: " + exception.getMessage());
            return false;
        }
    }

    @Override
    public @NonNull OrderManager getOrderManager() {
        return orderManager;
    }
}
