package com.chickennw.utils.models.menus.canvas;

import lombok.Getter;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import net.kyori.adventure.text.format.TextColor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntFunction;

public final class Canvas {

    private static final int LINE = 9;
    private static final int MAX_BLOCK = 256;
    private static final int MAX_LINE = 128;
    private static final int SHAPE = 0;
    private static final int FOREGROUND = 1;
    private static final int TEXT = 2;
    private static final int HIT = 3;
    private static final int HEAD = 8;

    private final CanvasKit kit = CanvasKit.get();
    @Getter
    private final int width;
    @Getter
    private final int height;
    private final boolean singleLine;
    private final List<Placement> placements = new ArrayList<>();
    private final List<Fill> fills = new ArrayList<>();
    private int order;

    public Canvas(int width, int height) {
        this(width, height, false);
    }

    private Canvas(int width, int height, boolean singleLine) {
        this.width = width;
        this.height = height;
        this.singleLine = singleLine;
    }

    public static Canvas line() {
        return new Canvas(0, LINE, true);
    }

    public Canvas rect(int x, int y, int width, int height, TextColor color) {
        if (width > 0 && height > 0) fills.add(new Fill(order++, x, y, width, height, color, null, false, false));
        return this;
    }

    public Canvas click(int x, int y, int width, int height, ClickEvent click) {
        if (width > 0 && height > 0) fills.add(new Fill(order++, x, y, width, height, null, click, false, false));
        return this;
    }

    public Canvas roundRect(int x, int y, int width, int height, int radius, TextColor fill, TextColor stroke) {
        if (fill != null) {
            rect(x + radius, y, width - radius * 2, height, fill);
            rect(x, y + radius, radius, height - radius * 2, fill);
            rect(x + width - radius, y + radius, radius, height - radius * 2, fill);
            corners(x, y, width, height, radius, false, fill, true);
        }
        if (stroke != null) {
            hairline(x + radius, y, width - radius * 2, false, false, stroke);
            hairline(x + radius, y + height - 1, width - radius * 2, false, true, stroke);
            hairline(x, y + radius, height - radius * 2, true, false, stroke);
            hairline(x + width - 1, y + radius, height - radius * 2, true, true, stroke);
            corners(x, y, width, height, radius, true, stroke, true);
        }
        return this;
    }

    public Canvas roundRectTop(int x, int y, int width, int height, int radius, TextColor fill) {
        rect(x + radius, y, width - radius * 2, radius, fill);
        rect(x, y + radius, width, height - radius, fill);
        corners(x, y, width, height, radius, false, fill, false);
        return this;
    }

    public Canvas hairline(int x, int y, int length, boolean vertical, boolean far, TextColor color) {
        if (length <= 0) return this;
        if (vertical) {
            fills.add(new Fill(order++, x, y, 1, length, color, null, true, far));
            return this;
        }
        int current = order++;
        for (int[] piece : cover(length, MAX_LINE)) {
            int index = Integer.numberOfTrailingZeros(piece[1]);
            place(current, SHAPE, x + piece[0], y, 1, piece[1] + 1, offset -> kit.line(false, far, index, offset), color, null);
        }
        return this;
    }

    public Canvas icon(int x, int y, String texture) {
        int[] icon = kit.icon(texture);
        place(order++, FOREGROUND, x, y, 16, icon[1], offset -> kit.icon(icon[0], offset), null, null);
        return this;
    }

    public Canvas head(float x, int y, PlayerHeadObjectContents head) {
        int line = singleLine ? 0 : Math.floorDiv(y + 1, LINE);
        placements.add(new Placement(line, FOREGROUND, order++, x, HEAD, null, null, null, null, line * LINE - 1, line * LINE + 7,
            Component.object(head).color(NamedTextColor.WHITE)));
        return this;
    }

    public Canvas toggle(int x, int y, boolean enabled) {
        place(order++, FOREGROUND, x, y, kit.toggle()[1], kit.toggle()[0] + 1, offset -> kit.toggle(enabled, offset), null, null);
        return this;
    }

    public Canvas text(float x, int y, String value, CanvasText style, TextColor color) {
        CanvasKit.TextMetrics metrics = kit.metrics(style);
        int line = singleLine ? 0 : Math.floorDiv(y, LINE);
        int shift = Math.round(y + metrics.ascent() - 7 - line * LINE);
        placements.add(new Placement(line, TEXT, order++, x, kit.width(value, style), value, kit.textKey(style, shift), color, null,
            y, y + (int) Math.ceil(metrics.lineHeight()), null));
        return this;
    }

    public float width(String value, CanvasText style) {
        return kit.width(value, style);
    }

    public Component build() {
        List<int[]> cuts = new ArrayList<>();
        fills.forEach(fill -> expand(fill, cuts));
        int lines = singleLine ? 1 : Math.max(1, Math.ceilDiv(height, LINE));
        placements.sort(Comparator.comparingInt(Placement::line).thenComparingInt(Placement::layer).thenComparingInt(Placement::order));

        TextComponent.Builder root = Component.text().shadowColor(ShadowColor.none());
        int next = 0;
        for (int line = 0; line < lines; line++) {
            if (line > 0) root.appendNewline();
            float cursor = 0;
            while (next < placements.size() && placements.get(next).line() <= line) {
                Placement placement = placements.get(next++);
                if (placement.line() < line) continue;
                int move = Math.round(placement.x() - cursor);
                String spaces = kit.spaces(move);
                if (placement.content() != null) {
                    root.append(Component.text(spaces).font(kit.fontKey()));
                    root.append(placement.content());
                } else if (placement.layer() != TEXT && placement.click() == null) {
                    root.append(Component.text(spaces + placement.glyphs()).font(placement.font()).color(placement.color()));
                } else {
                    root.append(Component.text(spaces).font(kit.fontKey()));
                    root.append(Component.text(placement.glyphs()).font(placement.font()).color(placement.color()).clickEvent(placement.click()));
                }
                cursor += move + placement.advance();
            }
            if (!singleLine) root.append(Component.text(kit.spaces(Math.round(width - cursor))).font(kit.fontKey()));
        }
        return root.asComponent();
    }

    private void corners(int x, int y, int width, int height, int radius, boolean ring, TextColor color, boolean bottom) {
        int current = order++;
        place(current, SHAPE, x, y, radius, radius + 1, offset -> kit.corner(radius, ring, 0, offset), color, null);
        place(current, SHAPE, x + width - radius, y, radius, radius + 1, offset -> kit.corner(radius, ring, 1, offset), color, null);
        if (!bottom) return;
        place(current, SHAPE, x, y + height - radius, radius, radius + 1, offset -> kit.corner(radius, ring, 2, offset), color, null);
        place(current, SHAPE, x + width - radius, y + height - radius, radius, radius + 1, offset -> kit.corner(radius, ring, 3, offset), color, null);
    }

    private void expand(Fill fill, List<int[]> cuts) {
        if (fill.click() != null) {
            for (int[] strip : cover(fill.height(), MAX_BLOCK)) blocks(fill, fill.y() + strip[0], strip[1]);
            return;
        }
        List<Integer> bounds = new ArrayList<>(List.of(fill.y(), fill.y() + fill.height()));
        for (int[] cut : cuts)
            if (cut[0] < fill.x() + fill.width() && cut[1] > fill.x() && cut[2] > fill.y() && cut[2] < fill.y() + fill.height()
                && !blocked(fill, cut[2], false)) bounds.add(cut[2]);
        List<Integer> sorted = new ArrayList<>();
        for (int bound : bounds.stream().distinct().sorted().toList())
            if (sorted.isEmpty() || bound == fill.y() + fill.height() || Math.floorDiv(bound, LINE) != Math.floorDiv(sorted.getLast(), LINE)) sorted.add(bound);
        for (int index = 0; index + 1 < sorted.size(); index++) {
            int top = sorted.get(index);
            int length = sorted.get(index + 1) - top;
            if (fill.line()) {
                for (int[] piece : cover(length, MAX_LINE)) {
                    int lengthIndex = Integer.numberOfTrailingZeros(piece[1]);
                    place(fill.order(), SHAPE, fill.x(), top + piece[0], piece[1], 2, offset -> kit.line(true, fill.far(), lengthIndex, offset), fill.color(), null);
                }
                continue;
            }
            for (int[] strip : strips(fill, top, length)) {
                blocks(fill, top + strip[0], strip[1]);
                cuts.add(new int[]{fill.x(), fill.x() + fill.width(), top + strip[0]});
            }
        }
    }

    private void blocks(Fill fill, int top, int size) {
        boolean hit = fill.click() != null;
        int heightIndex = Integer.numberOfTrailingZeros(size);
        for (int[] piece : cover(fill.width(), MAX_BLOCK)) {
            int widthIndex = Integer.numberOfTrailingZeros(piece[1]);
            place(fill.order(), hit ? HIT : SHAPE, fill.x() + piece[0], top, size, piece[1] + 1,
                offset -> kit.block(hit, widthIndex, heightIndex, offset), fill.color(), fill.click());
        }
    }

    private List<int[]> strips(Fill fill, int origin, int height) {
        List<int[]> strips = new ArrayList<>();
        int start = 0;
        int covered = 0;
        while (covered < height) {
            boolean placed = false;
            for (int size = Math.min(MAX_BLOCK, Integer.highestOneBit(height)); size >= 1 && !placed; size >>= 1) {
                int last = Math.min(covered, height - size);
                for (int top = last; top > covered - size && top >= start; top--) {
                    if (top != 0 && blocked(fill, origin + top, true)) continue;
                    strips.add(new int[]{top, size});
                    start = top;
                    covered = top + size;
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                int size = Math.min(MAX_BLOCK, Integer.highestOneBit(height - covered));
                strips.add(new int[]{covered, size});
                covered += size;
            }
        }
        return strips;
    }

    private boolean blocked(Fill fill, int top, boolean includeFills) {
        int line = Math.floorDiv(top, LINE);
        for (Placement placement : placements) {
            if (placement.order() > fill.order() && placement.line() < line && placement.layer() != HIT
                && placement.top() < top && placement.bottom() > top
                && placement.x() < fill.x() + fill.width() && placement.x() + placement.advance() > fill.x()) return true;
        }
        if (!includeFills) return false;
        for (Fill other : fills) {
            if (other.order() > fill.order() && other.click() == null && !other.line() && other.y() < top && other.y() + other.height() > top
                && Math.floorDiv(other.y(), LINE) < line && other.x() < fill.x() + fill.width() && other.x() + other.width() > fill.x()) return true;
        }
        return false;
    }

    private static List<int[]> cover(int length, int max) {
        List<int[]> pieces = new ArrayList<>();
        int position = 0;
        while (length - position > max) {
            pieces.add(new int[]{position, max});
            position += max;
        }
        int remaining = length - position;
        if (remaining <= 0) return pieces;
        int size = Integer.highestOneBit(remaining);
        pieces.add(new int[]{position, size});
        if (size != remaining) pieces.add(new int[]{length - size, size});
        return pieces;
    }

    private void place(int order, int layer, float x, int top, int height, float advance, IntFunction<String> glyph, TextColor color, ClickEvent click) {
        int line = singleLine ? 0 : Math.floorDiv(top, LINE);
        String glyphs = glyph.apply(top - line * LINE);
        placements.add(new Placement(line, layer, order, x, advance, glyphs, kit.fontKey(glyphs), color, click, top, top + height, null));
    }

    private record Fill(int order, int x, int y, int width, int height, TextColor color, ClickEvent click, boolean line, boolean far) {
    }

    private record Placement(int line, int layer, int order, float x, float advance, String glyphs, Key font,
                             TextColor color, ClickEvent click, int top, int bottom, Component content) {
    }
}
