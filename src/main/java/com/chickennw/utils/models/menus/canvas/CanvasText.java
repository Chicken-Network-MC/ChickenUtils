package com.chickennw.utils.models.menus.canvas;

import java.util.Locale;

public enum CanvasText {
    TITLE,
    HEADING,
    LABEL,
    ROW,
    BODY,
    MEDIUM,
    BUTTON;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
