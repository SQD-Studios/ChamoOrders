package com.sqdstudios.chamoorders.databases;

import com.zaxxer.hikari.HikariConfig;
import org.bukkit.plugin.Plugin;

import java.io.File;

public class SqliteDatabase extends AbstractSqlDatabase {

    public SqliteDatabase(Plugin plugin) {
        super(plugin);
    }

    @Override
    protected void configure(HikariConfig config) {
        File dataFolder = plugin.getDataFolder();
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            throw new IllegalStateException("Could not create the plugin data folder");
        }

        File databaseFile = new File(dataFolder, "sqlite.db");
        config.setJdbcUrl("jdbc:sqlite:" + databaseFile.getAbsolutePath());
        config.setPoolName("ChamoOrders-SQLite");
        config.setMaximumPoolSize(1); // SQLite only supports one writer at a time
    }
}
