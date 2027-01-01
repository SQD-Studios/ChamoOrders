package com.sqdstudios.chamoorders.commands;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.inventory.orders.MainOrder;
import net.strokkur.commands.Aliases;
import net.strokkur.commands.Command;
import net.strokkur.commands.Executes;
import net.strokkur.commands.paper.Executor;
import net.strokkur.commands.permission.Permission;
import org.bukkit.entity.Player;

import java.util.Optional;

@Command("order")
@Aliases({"orders"})
public class OrderCommand {

    private final ChamoOrdersPlugin plugin;

    public OrderCommand(ChamoOrdersPlugin plugin) {
        this.plugin = plugin;
    }

    @Executes
    @Permission("chamoorders.order")
    public void onExecute(@Executor Player player, Optional<String> search) {
        new MainOrder(player, plugin).open(search.orElse(null));
    }
}
