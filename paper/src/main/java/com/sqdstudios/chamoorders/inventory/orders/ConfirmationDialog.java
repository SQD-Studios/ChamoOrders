package com.sqdstudios.chamoorders.inventory.orders;

import com.sqdstudios.chamoorders.ChamoOrdersPlugin;
import com.sqdstudios.chamoorders.Messages;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NonNull;

import java.util.List;
import java.util.function.Consumer;

final class ConfirmationDialog {

    private ConfirmationDialog() {
    }

    static void open(ChamoOrdersPlugin plugin, @NonNull Component title, @NonNull List<Component> lines,
                     @NonNull Player player, @NonNull Consumer<Boolean> callback) {
        List<PlainMessageDialogBody> body = lines.stream()
                .map(DialogBody::plainMessage)
                .toList();

        Dialog dialog = Dialog.create(builder ->
                builder.empty()
                        .base(DialogBase.builder(title)
                                .body(body)
                                .build())
                        .type(DialogType.confirmation(
                                ActionButton.create(
                                        Messages.parse(plugin, player, "dialogs.confirm.confirm-yes"),
                                        Messages.parse(plugin, player, "dialogs.confirm.confirm-yes-hover"),
                                        100,
                                        DialogAction.staticAction(ClickEvent.callback(_ -> callback.accept(true)))
                                ),
                                ActionButton.create(
                                        Messages.parse(plugin, player, "dialogs.confirm.confirm-no"),
                                        Messages.parse(plugin, player, "dialogs.confirm.confirm-no-hover"),
                                        100,
                                        DialogAction.staticAction(ClickEvent.callback(_ -> callback.accept(false))))
                        ))
        );

        player.showDialog(dialog);
    }
}
