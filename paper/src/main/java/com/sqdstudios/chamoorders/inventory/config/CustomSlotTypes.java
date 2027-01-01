package com.sqdstudios.chamoorders.inventory.config;

import com.sqdstudios.sqdlib.paper.chamogui.config.GuiSlot;
import com.sqdstudios.sqdlib.paper.chamogui.config.SlotType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class CustomSlotTypes {

    private CustomSlotTypes() {
    }

    public static List<GuiSlot> parseSlots(ConfigurationSection section) {
        List<GuiSlot> slotsList = new ArrayList<>();
        if (section == null) {
            return slotsList;
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection slotSection = section.getConfigurationSection(key);
            if (slotSection == null) {
                continue;
            }

            SlotType type = parseSlotType(slotSection.getString("type", "Decorative"), slotSection);
            Material material = Material.matchMaterial(slotSection.getString("material", "STONE"));
            if (material == null) {
                material = Material.STONE;
            }

            List<String> lore = slotSection.getStringList("lore").stream()
                    .filter(Objects::nonNull)
                    .toList();

            slotsList.add(new GuiSlot(
                    type,
                    slotSection.getInt("slot"),
                    material,
                    slotSection.getString("name", ""),
                    lore,
                    slotSection.getBoolean("glow", false)
            ));
        }
        return slotsList;
    }

    public static SlotType parseSlotType(String typeStr, ConfigurationSection section) {
        return switch (typeStr.toUpperCase()) {
            case "FILTERSLOT" -> new FilterSlot();
            case "BACKSLOT" -> new BackSlot();
            case "ACTIONSLOT" -> new SlotType.ActionSlot(section.getString("action", ""));
            case "SEARCHSLOT" -> new SearchSlot();
            case "PREVIOUSPAGE" -> new SlotType.PreviousPage();
            case "NEXTPAGE" -> new SlotType.NextPage();
            case "DELIVERITEMS" -> new DeliverItems();
            case "OPENDELIVERUI" -> new OpenDeliverUi();
            case "OPENYOURORDERGUI" -> new OpenYourOrderGui();
            case "ORDERITEMSLOT" -> new OrderItemSlot();
            case "ORDERINFO" -> new OrderInfo();
            case "COLLECTITEMS" -> new CollectItems();
            case "CANCELORDER" -> new CancelOrder();
            case "CONFIRMDELIVERY" -> new ConfirmDelivery();
            case "CANCELDELIVERY" -> new CancelDelivery();
            default -> new SlotType.Decorative();
        };
    }

    public record OrderItemSlot() implements SlotType {
    }

    public record SearchSlot() implements SlotType {
    }

    public record FilterSlot() implements SlotType {
    }

    public record BackSlot() implements SlotType {
    }

    public record DeliverItems() implements SlotType {
    }

    public record OpenDeliverUi() implements SlotType {
    }

    public record OpenYourOrderGui() implements SlotType {
    }

    public record OrderInfo() implements SlotType {
    }

    public record CollectItems() implements SlotType {
    }

    public record CancelOrder() implements SlotType {
    }

    public record ConfirmDelivery() implements SlotType {
    }

    public record CancelDelivery() implements SlotType {
    }
}
