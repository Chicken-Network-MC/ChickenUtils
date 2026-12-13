package com.chickennw.utils.models.menus;

import com.chickennw.utils.utils.HeadUtils;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.viaversion.viaversion.api.Via;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

public final class DialogMenus {

    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyzçğıöşü";
    private static final String SMALL_CAPS = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢᴄɢɪᴏꜱᴜ";
    private static final int MINIMUM_PROTOCOL = 771;
    private static final int OBJECT_PROTOCOL = 773;
    private static final int ITEMS_ATLAS_PROTOCOL = 774;
    private static final ClickCallback.Options OPTIONS = ClickCallback.Options.builder()
        .uses(ClickCallback.UNLIMITED_USES)
        .lifetime(Duration.ofMinutes(10))
        .build();

    private DialogMenus() {
    }

    public static boolean supports(Player player) {
        return protocol(player) >= MINIMUM_PROTOCOL;
    }

    public static boolean supportsHeads(Player player) {
        return protocol(player) >= OBJECT_PROTOCOL;
    }

    private static int protocol(Player player) {
        return Bukkit.getPluginManager().isPluginEnabled("ViaVersion")
            ? Via.getAPI().getPlayerVersion(player.getUniqueId())
            : player.getProtocolVersion();
    }

    public static void open(Player player, Supplier<Dialog> dialog, Runnable fallback) {
        if (supports(player)) player.showDialog(dialog.get());
        else fallback.run();
    }

    public static Component icon(Player viewer, String sprite, String label) {
        return icon(viewer, sprite, Component.text(label));
    }

    public static Component icon(Player viewer, String sprite, Component label) {
        int protocol = protocol(viewer);
        if (protocol < OBJECT_PROTOCOL) return label;
        Key atlas = Key.key(protocol >= ITEMS_ATLAS_PROTOCOL ? "items" : "blocks");
        return Component.object(ObjectContents.sprite(atlas, Key.key("item/" + sprite))).appendSpace().append(label);
    }

    public static Component playerName(Player viewer, UUID uuid, String name, Component label) {
        if (!supportsHeads(viewer)) return label;
        return withHead(uuid, name, uuid == null ? null : HeadUtils.getCachedTexture(uuid), label);
    }

    public static Component playerName(Player viewer, String name, String texture, Component label) {
        if (!supportsHeads(viewer)) return label;
        return withHead(null, name, texture, label);
    }

    private static Component withHead(UUID uuid, String name, String texture, Component label) {
        boolean hasName = name != null && !name.isBlank();
        if (texture == null || texture.isBlank()) {
            if (uuid == null && !hasName) return label;
            Player online = uuid == null ? Bukkit.getPlayerExact(name) : Bukkit.getPlayer(uuid);
            if (online != null)
                texture = online.getPlayerProfile().getProperties().stream()
                    .filter(property -> property.getName().equals("textures"))
                    .map(ProfileProperty::getValue).findFirst().orElse(null);
        }
        PlayerHeadObjectContents head;
        if (texture != null && !texture.isBlank())
            head = ObjectContents.playerHead().profileProperty(PlayerHeadObjectContents.property("textures", texture)).build();
        else head = hasName ? ObjectContents.playerHead(name) : ObjectContents.playerHead(uuid);
        return Component.empty().append(Component.object(head).color(NamedTextColor.WHITE)).appendSpace().append(label);
    }

    public static Component smallCaps(Component label) {
        if (label instanceof TextComponent text) {
            StringBuilder content = new StringBuilder(text.content());
            for (int i = 0; i < content.length(); i++) {
                int index = ALPHABET.indexOf(Character.toLowerCase(content.charAt(i)));
                if (index >= 0) content.setCharAt(i, SMALL_CAPS.charAt(index));
            }
            label = text.content(content.toString());
        }
        if (label.children().isEmpty()) return label;
        return label.children(label.children().stream().map(DialogMenus::smallCaps).toList());
    }

    public static DialogBody message(Component text) {
        return DialogBody.plainMessage(smallCaps(text));
    }

    public static DialogBody message(Component text, int width) {
        return DialogBody.plainMessage(smallCaps(text), width);
    }

    public static TextDialogInput.Builder textInput(String key, Component label) {
        return DialogInput.text(key, smallCaps(label));
    }

    public static Dialog dialog(Component title, List<DialogBody> body, List<DialogInput> inputs, List<ActionButton> buttons, int columns) {
        DialogBase base = DialogBase.builder(smallCaps(title))
            .canCloseWithEscape(true)
            .pause(false)
            .afterAction(DialogBase.DialogAfterAction.NONE)
            .body(body)
            .inputs(inputs)
            .build();
        DialogType type = DialogType.multiAction(buttons).columns(columns).build();
        return Dialog.create(factory -> factory.empty().base(base).type(type));
    }

    public static ActionButton button(Component label, int width, BiConsumer<Player, DialogResponseView> action) {
        return button(label, null, width, action);
    }

    public static ActionButton button(Component label, Component tooltip, int width, BiConsumer<Player, DialogResponseView> action) {
        return ActionButton.builder(smallCaps(label))
            .tooltip(tooltip == null ? null : smallCaps(tooltip))
            .width(Math.clamp(width, 1, 1024))
            .action(DialogAction.customClick((response, audience) -> {
                if (audience instanceof Player player) action.accept(player, response);
            }, OPTIONS))
            .build();
    }

    public static ActionButton closeButton(Component label, int width) {
        return ActionButton.builder(smallCaps(label))
            .width(Math.clamp(width, 1, 1024))
            .action(DialogAction.customClick((response, audience) -> audience.closeDialog(), OPTIONS))
            .build();
    }
}
