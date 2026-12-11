package com.chickennw.utils.models.menus.canvas;

import com.google.gson.Gson;
import net.kyori.adventure.key.Key;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record CanvasKit(String font, String textFont, int offsets, int blockOffsets, List<Integer> blockSizes,
                        List<Integer> lineLengths, List<Integer> radii, int[] spacePowers, int[] shifts, int[] toggle, int[] glyphFonts,
                        Map<String, Integer> bases, Map<String, int[]> icons, Map<String, TextMetrics> text) {

    public static final float FALLBACK_ADVANCE = 6;
    private static CanvasKit instance;

    public static synchronized CanvasKit get() {
        if (instance != null) return instance;

        try (Reader reader = new InputStreamReader(Objects.requireNonNull(CanvasKit.class.getClassLoader().getResourceAsStream("chickenui/kit.json")), StandardCharsets.UTF_8)) {
            instance = new Gson().fromJson(reader, CanvasKit.class);
            return instance;
        } catch (Exception exception) {
            throw new IllegalStateException("chickenui/kit.json could not be read", exception);
        }
    }

    public Key fontKey() {
        return Key.key(font);
    }

    public Key fontKey(String glyphs) {
        int index = Arrays.binarySearch(glyphFonts, glyphs.codePointAt(0));
        return Key.key(font + "/" + (index >= 0 ? index : -index - 2));
    }

    public Key textKey(CanvasText style, int shift) {
        return Key.key(textFont + style.id() + "_" + Math.clamp(shift, shifts[0], shifts[1]));
    }

    public TextMetrics metrics(CanvasText style) {
        return text.get(style.id());
    }

    public float width(String value, CanvasText style) {
        Map<String, Float> advances = metrics(style).advances();
        float width = 0;
        for (int index = 0; index < value.length(); ) {
            int codepoint = value.codePointAt(index);
            width += advances.getOrDefault(Character.toString(codepoint), FALLBACK_ADVANCE);
            index += Character.charCount(codepoint);
        }
        return width;
    }

    public String block(boolean hit, int widthIndex, int heightIndex, int offset) {
        int base = bases.get(hit ? "hit" : "solid");
        return glyph(base + (widthIndex * blockSizes.size() + heightIndex) * blockOffsets + offset);
    }

    public String line(boolean vertical, boolean far, int lengthIndex, int offset) {
        String kind = vertical ? (far ? "vlineRight" : "vlineLeft") : (far ? "hlineBottom" : "hlineTop");
        return glyph(bases.get(kind) + lengthIndex * offsets + offset);
    }

    public String corner(int radius, boolean ring, int corner, int offset) {
        int index = (radii.indexOf(radius) * 2 + (ring ? 1 : 0)) * 4 + corner;
        return glyph(bases.get("corner") + index * offsets + offset);
    }

    public String toggle(boolean enabled, int offset) {
        return glyph(bases.get("toggle") + (enabled ? 0 : 1) * offsets + offset);
    }

    public int[] icon(String texture) {
        return icons.getOrDefault(texture, icons.get("item/barrier"));
    }

    public String icon(int index, int offset) {
        return glyph(bases.get("icon") + index * offsets + offset);
    }

    public String spaces(float distance) {
        StringBuilder spaces = new StringBuilder();
        int powers = spacePowers[1] - spacePowers[0] + 1;
        int base = bases.get("space") + (distance < 0 ? powers : 0);
        float remaining = Math.abs(distance);
        for (int power = spacePowers[1]; power >= spacePowers[0]; power--) {
            float step = (float) Math.pow(2, power);
            while (remaining >= step) {
                spaces.appendCodePoint(base + power - spacePowers[0]);
                remaining -= step;
            }
        }
        return spaces.toString();
    }

    private static String glyph(int codepoint) {
        return Character.toString(codepoint);
    }

    public record TextMetrics(float size, float ascent, float lineHeight, Map<String, Float> advances) {
    }
}
