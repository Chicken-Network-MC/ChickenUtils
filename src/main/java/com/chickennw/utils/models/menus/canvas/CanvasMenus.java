package com.chickennw.utils.models.menus.canvas;

import com.viaversion.viaversion.api.Via;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.floodgate.api.FloodgateApi;

import java.time.Duration;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class CanvasMenus {

    private static final int WRAP_MARGIN = 40;
    private static final int MINIMUM_PROTOCOL = 772;
    private static final int HEAD_PROTOCOL = 773;
    private static final ClickCallback.Options OPTIONS = ClickCallback.Options.builder()
        .uses(ClickCallback.UNLIMITED_USES)
        .lifetime(Duration.ofMinutes(10))
        .build();

    private CanvasMenus() {
    }

    public static boolean supports(Player player) {
        return supports(player, MINIMUM_PROTOCOL);
    }

    public static boolean supportsHeads(Player player) {
        return supports(player, HEAD_PROTOCOL);
    }

    private static boolean supports(Player player, int minimumProtocol) {
        if (Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId())) return false;
        return !Bukkit.getPluginManager().isPluginEnabled("ViaVersion") || Via.getAPI().getPlayerVersion(player.getUniqueId()) >= minimumProtocol;
    }

    public static void open(Player player, Supplier<Dialog> canvas, Runnable fallback) {
        if (supports(player)) player.showDialog(canvas.get());
        else fallback.run();
    }

    public static Dialog dialog(Component title, Canvas canvas, Component closeLabel) {
        return dialog(title, canvas, List.of(), List.of(closeButton(closeLabel, canvas.getWidth())));
    }

    public static Dialog dialog(Component title, Canvas canvas, List<DialogInput> inputs, List<ActionButton> buttons) {
        DialogBase base = DialogBase.builder(title)
            .canCloseWithEscape(true)
            .pause(false)
            .afterAction(DialogBase.DialogAfterAction.NONE)
            .body(List.of(DialogBody.plainMessage(canvas.build(), canvas.getWidth() + WRAP_MARGIN)))
            .inputs(inputs)
            .build();
        DialogType type = buttons.size() == 1 ? DialogType.notice(buttons.getFirst())
            : DialogType.multiAction(buttons).columns(Math.max(1, buttons.size())).build();
        return Dialog.create(factory -> factory.empty().base(base).type(type));
    }

    public static ActionButton button(Component label, int width, BiConsumer<Player, DialogResponseView> action) {
        return ActionButton.builder(label)
            .width(Math.clamp(width, 1, 1024))
            .action(DialogAction.customClick((response, audience) -> {
                if (audience instanceof Player player) action.accept(player, response);
            }, OPTIONS))
            .build();
    }

    public static ActionButton closeButton(Component label, int width) {
        return ActionButton.builder(label)
            .width(Math.clamp(width, 1, 1024))
            .action(DialogAction.customClick((response, audience) -> audience.closeDialog(), OPTIONS))
            .build();
    }

    public static Component title(String icon, String text, TextColor color, TextColor underline) {
        Canvas line = Canvas.line();
        float width = line.width(text, CanvasText.TITLE);
        return line.icon(0, 0, icon)
            .text(20, 2, text, CanvasText.TITLE, color)
            .rect(20, 17, (int) Math.ceil(width), 1, underline)
            .build();
    }

    public static Component label(String text, CanvasText style, TextColor color) {
        CanvasKit kit = CanvasKit.get();
        CanvasKit.TextMetrics metrics = kit.metrics(style);
        int shift = Math.round((9 - metrics.lineHeight()) / 2 + metrics.ascent() - 7);
        return Component.text(text, color).font(kit.textKey(style, shift)).shadowColor(ShadowColor.none());
    }

    public static ClickEvent click(Consumer<Player> action) {
        return ClickEvent.callback(audience -> {
            if (audience instanceof Player player) action.accept(player);
        }, OPTIONS);
    }
}
