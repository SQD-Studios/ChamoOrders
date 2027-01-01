package com.sqdstudios.chamoorders.databases;

import com.zaxxer.hikari.HikariConfig;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

public class MySqlDatabase extends AbstractSqlDatabase {

    public MySqlDatabase(Plugin plugin) {
        super(plugin);
    }

    @Override
    protected void configure(HikariConfig config) {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("database.credentials");
        if (section == null) {
            throw new IllegalStateException("Missing database.credentials section in config.yml");
        }

        String username = section.getString("username", "root");
        String password = section.getString("password", "");
        String host = section.getString("host", "localhost");
        String port = section.getString("port", "3306");
        String database = section.getString("database", "chamoorders");

        config.setJdbcUrl("jdbc:mysql://" + host + ":" + port + "/" + database);
        config.setUsername(username);
        config.setPassword(password);
        config.addDataSourceProperty("useUnicode", "true");
        config.addDataSourceProperty("characterEncoding", "utf8");
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "64");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        config.setPoolName("ChamoOrders-MySQL");
        // All database work goes through a single executor thread, so a full
        // default-sized pool just wastes idle connections.
        config.setMaximumPoolSize(3);
        config.setMinimumIdle(1);
    }
}
