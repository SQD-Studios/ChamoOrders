package com.sqdstudios.chamoorders;

import com.sqdstudios.chamoorders.api.ChamoOrdersApi;
import com.sqdstudios.chamoorders.api.database.DatabaseManager;
import com.sqdstudios.chamoorders.commands.AdminCommandBrigadier;
import com.sqdstudios.chamoorders.commands.OrderCommandBrigadier;
import com.sqdstudios.chamoorders.databases.MySqlDatabase;
import com.sqdstudios.chamoorders.databases.SqliteDatabase;
import com.sqdstudios.chamoorders.papi.ChamoOrdersPlaceholderApi;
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
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.NonNull;


public class ChamoOrdersPlugin extends JavaPlugin implements ChamoOrdersApi {

    private LanguageUtil languageUtil;
    private DatabaseManager databaseManager;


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
        connectDatabase();

        try {
            new EconomyUtil();
        } catch (
                Exception e) { // EconomyUtil throws an exception if it can't find the economy provider, so we want to disable the plugin if it happens
            // noinspection all
            setEnabled(false);
            return;
        }

        Bukkit.getServicesManager().register(ChamoOrdersApi.class, this, this, ServicePriority.Normal);

        init();

        registerCommands();

        ConfigUtil.loadOrAdapt(this, "config.yml");
        ConfigUtil.loadDataFile(this, "ui/inv/orders.yml");
        ConfigUtil.loadDataFile(this, "ui/inv/sellorders.yml");


        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ChamoOrdersPlaceholderApi(this).register();
        }

        registerListeners();

        LoggerUtil.log(LogType.INFO, "Finished enabling ChamoOrders");
    }

    @Override
    public void onDisable() {
        fastStats.shutdown();
        databaseManager.disconnect();
        getLogger().info(String.format("Disabled Version %s", this.getPluginMeta().getVersion()));
    }

    public void registerListeners() {
        getServer().getPluginManager().registerEvents(new GuiListener(), this);
    }

    private void init() {
        if (languageUtil == null) languageUtil = new LanguageUtil(this);
    }

    private void registerCommands() {
        this.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            AdminCommandBrigadier.register(event.registrar(), this);
            OrderCommandBrigadier.register(event.registrar(), this, databaseManager);
            LoggerUtil.log(LogType.INFO, "Successfully registered commands");
        });
    }

    public void connectDatabase() {
        switch (getConfig().getString("database.type", "sqlite").toLowerCase()) {
            case "mysql":
                this.databaseManager = new MySqlDatabase(this);
                break;
            case "sqlite":
                this.databaseManager = new SqliteDatabase(this);
                break;
        }
        databaseManager.connect();
    }

    @Override
    public @NonNull DatabaseManager getDatabaseManager() {
        return databaseManager;
    }
}