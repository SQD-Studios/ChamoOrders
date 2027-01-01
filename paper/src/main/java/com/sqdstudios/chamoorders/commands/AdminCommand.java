package com.sqdstudios.chamoorders.commands;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.inventory.orders.AdminOrders;
import com.sqdstudios.sqdlib.paper.util.ColorUtil;
import net.strokkur.commands.Aliases;
import net.strokkur.commands.Command;
import net.strokkur.commands.Executes;
import net.strokkur.commands.paper.Executor;
import net.strokkur.commands.permission.Permission;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

@Command("chamoorders")
@Aliases({"ordersadmin", "orderadmin"})
@Permission("chamoorders.admin")
public class AdminCommand {
    private final ChamoOrdersPlugin plugin;

    public AdminCommand(ChamoOrdersPlugin plugin) {
        this.plugin = plugin;
    }


    @Executes
    public void execute(@Executor Player sender) {
        new AdminOrders(plugin, sender).open();
    }

    @Executes("reload")
    @Permission("chamoorders.admin.reload")
    public void reload(CommandSender sender) {
        plugin.reloadResources();
        sender.sendMessage(ColorUtil.parse("<green>Successfully reloaded the configurations!"));
    }
}