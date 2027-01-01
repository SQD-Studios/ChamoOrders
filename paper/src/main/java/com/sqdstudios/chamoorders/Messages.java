package com.sqdstudios.chamoorders;

import com.sqdstudios.sqdlib.paper.util.ColorUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

public final class Messages {

    private Messages() {
    }

    public static String raw(ChamoOrdersPlugin plugin, String key) {
        return plugin.getLanguageUtil().getMessage(key);
    }

    public static String raw(ChamoOrdersPlugin plugin, String key, Map<?, ?> placeholders) {
        Map<Object, Object> resolved = new HashMap<>();
        resolved.put("prefix", raw(plugin, "prefix"));
        if (placeholders != null) {
            resolved.putAll(placeholders);
        }
        return plugin.getLanguageUtil().getMessage(key, resolved);
    }

    public static Component parseRaw(@Nullable Player player, String rawMessage) {
        return ColorUtil.parse(player, rawMessage);
    }

    public static Component parse(ChamoOrdersPlugin plugin, @Nullable Player player, String key) {
        return ColorUtil.parse(player, raw(plugin, key));
    }

    public static Component parse(ChamoOrdersPlugin plugin, @Nullable Player player, String key, Map<?, ?> placeholders) {
        return ColorUtil.parse(player, raw(plugin, key, placeholders));
    }
}
