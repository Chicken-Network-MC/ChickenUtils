import hashlib
import io
import json
import math
import os
import re
import zipfile
from array import array
from pathlib import Path

import freetype
from fontTools import subset
from fontTools.ttLib.tables._g_l_y_f import Glyph
from fontTools.ttLib.tables.ttProgram import Program
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent
PROJECT = ROOT.parent
CLIENT_JAR = Path(os.environ.get("MC_CLIENT_JAR", Path.home() / ".gradle/caches/fabric-loom/26.2/minecraft-client.jar"))
OUT = ROOT / "out"
MANIFEST = PROJECT / "src/main/resources/chickenui/kit.json"
NAMESPACE = "chickenui"
PACK_FORMAT = 88
OVERSAMPLE = 12
GLYPH_PADDING = 7
OFFSETS = 9
BLOCK_OFFSETS = 18
BLOCK_SIZES = [1 << power for power in range(9)]
LINE_LENGTHS = [1 << power for power in range(8)]
RADII = [2, 4]
SHIFTS = range(0, 16)
STYLES = {
    "title": ("Bold", 11.5), "heading": ("Bold", 12.0), "label": ("Bold", 9.0), "row": ("Bold", 10.0),
    "body": ("Regular", 8.5), "medium": ("Medium", 8.5), "button": ("Medium", 9.0),
}
CHARSET = list(range(0x20, 0x7F)) + list(range(0xA0, 0x180)) + [0x2022, 0x2013, 0x2014, 0x2192, 0x2190, 0x2026]
TOGGLE = {"on": ("#b89018", "#f2cd3f", "#fff6cf", 23), "off": ("#53575b", "#545759", "#cfd1d1", 2)}
SPACE_POWERS = range(-6, 9)
FONT_PROVIDERS = 512

jar = zipfile.ZipFile(CLIENT_JAR)
files = {}
providers = []
next_char = 0xE000


def take(count=1):
    global next_char
    first = next_char
    next_char += count
    return first


def png(image):
    buffer = io.BytesIO()
    image.save(buffer, "PNG", optimize=True)
    return buffer.getvalue()


def bitmap(image, density, offset, char):
    gui_height = image.height // density
    needed = max(gui_height, 7 - offset)
    if needed > gui_height:
        padded = Image.new("RGBA", (image.width, needed * density), (0, 0, 0, 0))
        padded.paste(image, (0, 0))
        image = padded
    if image.crop((image.width - 1, 0, image.width, image.height)).getextrema()[3][1] == 0:
        image = image.copy()
        image.putpixel((image.width - 1, 0), (0, 0, 0, 1))
    data = png(image)
    path = f"{NAMESPACE}:font/{hashlib.sha1(data).hexdigest()[:16]}.png"
    files[f"assets/{NAMESPACE}/textures/font/{path.split('/')[-1]}"] = data
    providers.append({"type": "bitmap", "file": path, "height": needed, "ascent": 7 - offset, "chars": [chr(char)]})


def blocks(alpha):
    base = take(len(BLOCK_SIZES) * len(BLOCK_SIZES) * BLOCK_OFFSETS)
    for wi, width in enumerate(BLOCK_SIZES):
        for hi, height in enumerate(BLOCK_SIZES):
            image = Image.new("RGBA", (width, height), (255, 255, 255, alpha))
            for offset in range(BLOCK_OFFSETS):
                bitmap(image, 1, offset, base + (wi * len(BLOCK_SIZES) + hi) * BLOCK_OFFSETS + offset)
    return base


def hairlines(vertical, far):
    base = take(len(LINE_LENGTHS) * OFFSETS)
    for li, length in enumerate(LINE_LENGTHS):
        size = (2, length * 2) if vertical else (length * 2, 2)
        image = Image.new("RGBA", size, (0, 0, 0, 0))
        box = ((1, 0, 1, length * 2 - 1) if far else (0, 0, 0, length * 2 - 1)) if vertical else ((0, 1, length * 2 - 1, 1) if far else (0, 0, length * 2 - 1, 0))
        ImageDraw.Draw(image).rectangle(box, fill=(255, 255, 255, 255))
        for offset in range(OFFSETS):
            bitmap(image, 2, offset, base + li * OFFSETS + offset)
    return base


def quarter(radius, ring, corner):
    scale = 4
    size = radius * OVERSAMPLE
    big = Image.new("L", (size * 2 * scale, size * 2 * scale), 0)
    draw = ImageDraw.Draw(big)
    draw.ellipse((0, 0, size * 2 * scale - 1, size * 2 * scale - 1), fill=255)
    if ring:
        inset = OVERSAMPLE // 2 * scale
        draw.ellipse((inset, inset, size * 2 * scale - 1 - inset, size * 2 * scale - 1 - inset), fill=0)
    mask = big.resize((size * 2, size * 2), Image.LANCZOS)
    x = 0 if corner in ("tl", "bl") else size
    y = 0 if corner in ("tl", "tr") else size
    alpha = mask.crop((x, y, x + size, y + size))
    image = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    image.putalpha(alpha)
    return image


def corners():
    base = take(len(RADII) * 2 * 4 * OFFSETS)
    index = 0
    for radius in RADII:
        for ring in (False, True):
            for corner in ("tl", "tr", "bl", "br"):
                image = quarter(radius, ring, corner)
                for offset in range(OFFSETS):
                    bitmap(image, OVERSAMPLE, offset, base + index * OFFSETS + offset)
                index += 1
    return base


def toggles():
    base = take(2 * OFFSETS)
    factor = OVERSAMPLE // 2
    for state_index, (fill, stroke, knob, knob_x) in enumerate(TOGGLE.values()):
        image = Image.new("RGBA", (42 * factor, 18 * factor), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        draw.rounded_rectangle((0, 0, 42 * factor - 1, 18 * factor - 1), 9 * factor, fill=fill, outline=stroke, width=factor)
        draw.rounded_rectangle((knob_x * factor, 2 * factor, (knob_x + 16) * factor - 1, 16 * factor - 1), 6 * factor, fill=knob)
        for offset in range(OFFSETS):
            bitmap(image, OVERSAMPLE, offset, base + state_index * OFFSETS + offset)
    return base


def spaces():
    base = take(len(SPACE_POWERS) * 2)
    advances = {}
    for index, power in enumerate(SPACE_POWERS):
        advances[chr(base + index)] = 2.0 ** power
        advances[chr(base + len(SPACE_POWERS) + index)] = -(2.0 ** power)
    providers.append({"type": "space", "advances": advances})
    return base


def icons():
    base = 0xF0000
    names = sorted(
        name for name in jar.namelist()
        if re.fullmatch(r"assets/minecraft/textures/item/[a-z0-9_]+\.png", name)
        and not re.search(r"(overlay|_\d\d)\.png$", name.replace("_00.png", ".png"))
    )
    table = {}
    for index, name in enumerate(names):
        image = Image.open(io.BytesIO(jar.read(name))).convert("RGBA")
        if image.width != 16 or image.height % 16:
            continue
        frame = image.crop((0, 0, 16, 16))
        columns = [x for x in range(16) if frame.crop((x, 0, x + 1, 16)).getextrema()[3][1] > 0]
        texture = name.removeprefix("assets/minecraft/textures/").removesuffix(".png")
        key = texture.removesuffix("_00")
        table[key] = [index, (columns[-1] + 1 if columns else 0) + 1]
        rows = image.height // 16
        for offset in range(OFFSETS):
            providers.append({
                "type": "bitmap", "file": f"minecraft:{texture}.png", "height": 16, "ascent": 7 - offset,
                "chars": [chr(base + index * OFFSETS + offset)] + ["\u0000"] * (rows - 1),
            })
    return base, table


def pad_glyphs(face, size):
    pad = math.ceil(GLYPH_PADDING / (size * OVERSAMPLE) * face["head"].unitsPerEm)
    glyphs = face["glyf"]
    metrics = face["hmtx"].metrics
    simple = {}
    for name in face.getGlyphOrder():
        glyph = glyphs[name]
        if glyph.isComposite():
            coordinates, ends, flags = glyph.getCoordinates(glyphs)
            simple[name] = (coordinates, list(ends), [flag & 1 for flag in flags])
    for name, (coordinates, ends, flags) in simple.items():
        glyph = Glyph()
        glyph.numberOfContours = len(ends)
        glyph.coordinates = coordinates
        glyph.endPtsOfContours = ends
        glyph.flags = array("B", flags)
        glyph.program = Program()
        glyph.program.fromBytecode(b"")
        glyphs[name] = glyph
    for name in face.getGlyphOrder():
        glyph = glyphs[name]
        if glyph.numberOfContours <= 0:
            continue
        glyph.recalcBounds(glyphs)
        x_min = glyph.xMin
        glyph.coordinates.extend([(glyph.xMin - pad, glyph.yMin - pad), (glyph.xMax + pad, glyph.yMax + pad)])
        glyph.flags.extend([1, 1])
        glyph.endPtsOfContours.extend([len(glyph.coordinates) - 2, len(glyph.coordinates) - 1])
        glyph.numberOfContours += 2
        glyph.recalcBounds(glyphs)
        advance, bearing = metrics[name]
        metrics[name] = (advance, bearing + glyph.xMin - x_min)


def text_fonts():
    table = {}
    for weight in ("Regular", "Medium", "Bold"):
        face = subset.load_font(str(ROOT / f"fonts/Roboto-{weight}.ttf"), subset.Options())
        subsetter = subset.Subsetter()
        subsetter.populate(unicodes=CHARSET)
        subsetter.subset(face)
        pad_glyphs(face, min(size for style_weight, size in STYLES.values() if style_weight == weight))
        buffer = io.BytesIO()
        face.save(buffer)
        files[f"assets/{NAMESPACE}/font/roboto-{weight.lower()}.ttf"] = buffer.getvalue()

    for style, (weight, size) in STYLES.items():
        face = freetype.Face(io.BytesIO(files[f"assets/{NAMESPACE}/font/roboto-{weight.lower()}.ttf"]))
        pixels = math.floor(size * OVERSAMPLE + 0.5)
        effective = pixels / OVERSAMPLE
        face.set_pixel_sizes(pixels, pixels)
        advances = {}
        for codepoint in CHARSET:
            index = face.get_char_index(codepoint)
            if index == 0:
                continue
            face.load_glyph(index, 0x400008)
            advances[chr(codepoint)] = face.glyph.advance.x / 64.0 / OVERSAMPLE
        ascent = face.ascender / face.units_per_EM * effective
        line_height = (face.ascender - face.descender) / face.units_per_EM * effective
        table[style] = {"size": size, "ascent": ascent, "lineHeight": line_height, "advances": advances}
        for shift in SHIFTS:
            files[f"assets/{NAMESPACE}/font/text/{style}_{shift}.json"] = json.dumps({"providers": [
                {"type": "ttf", "file": f"{NAMESPACE}:roboto-{weight.lower()}.ttf", "size": size, "oversample": float(OVERSAMPLE), "shift": [0.0, float(shift)]},
                {"type": "reference", "id": "minecraft:include/space"},
                {"type": "reference", "id": "minecraft:include/default"},
            ]}).encode()
    return table


def button_sprites():
    for name, fill, outline in (("button", "#252729", "#545759"), ("button_highlighted", "#2e3033", "#ffd22e"), ("button_disabled", "#1e1f21", "#3f4244")):
        image = Image.new("RGBA", (200, 20), (0, 0, 0, 0))
        ImageDraw.Draw(image).rounded_rectangle((0, 0, 199, 19), 3, fill=fill, outline=outline)
        path = f"assets/minecraft/textures/gui/sprites/widget/{name}.png"
        files[path] = png(image)
        files[path + ".mcmeta"] = jar.read(path + ".mcmeta")


def hide_dialog_warning():
    for name in ("warning_button", "warning_button_disabled", "warning_button_highlighted"):
        files[f"assets/minecraft/textures/gui/sprites/dialog/{name}.png"] = png(Image.new("RGBA", (20, 20), (0, 0, 0, 0)))


def build():
    bases = {
        "solid": blocks(255),
        "hit": blocks(1),
        "hlineTop": hairlines(False, False),
        "hlineBottom": hairlines(False, True),
        "vlineLeft": hairlines(True, False),
        "vlineRight": hairlines(True, True),
        "corner": corners(),
        "toggle": toggles(),
        "space": spaces(),
    }
    icon_base, icon_table = icons()
    bases["icon"] = icon_base
    text = text_fonts()
    button_sprites()
    hide_dialog_warning()
    files["assets/minecraft/shaders/core/text.fsh"] = (ROOT / "text.fsh").read_bytes()
    space = [provider for provider in providers if provider["type"] == "space"]
    glyphs = sorted((provider for provider in providers if provider["type"] != "space"), key=lambda provider: provider["chars"][0])
    glyph_fonts = []
    for start in range(0, len(glyphs), FONT_PROVIDERS):
        chunk = glyphs[start:start + FONT_PROVIDERS]
        files[f"assets/{NAMESPACE}/font/canvas/{len(glyph_fonts)}.json"] = json.dumps({"providers": chunk + space}, ensure_ascii=False).encode()
        glyph_fonts.append(ord(chunk[0]["chars"][0][0]))
    files[f"assets/{NAMESPACE}/font/canvas.json"] = json.dumps({"providers": space}, ensure_ascii=False).encode()

    manifest = {
        "font": f"{NAMESPACE}:canvas", "textFont": f"{NAMESPACE}:text/", "offsets": OFFSETS, "blockOffsets": BLOCK_OFFSETS,
        "blockSizes": BLOCK_SIZES, "lineLengths": LINE_LENGTHS, "radii": RADII, "spacePowers": [min(SPACE_POWERS), max(SPACE_POWERS)],
        "shifts": [min(SHIFTS), max(SHIFTS)], "toggle": [21, 9], "glyphFonts": glyph_fonts, "bases": bases, "icons": icon_table, "text": text,
    }
    MANIFEST.parent.mkdir(parents=True, exist_ok=True)
    MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    OUT.mkdir(exist_ok=True)
    pack = OUT / "chickenui-kit.zip"
    with zipfile.ZipFile(pack, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("pack.mcmeta", json.dumps({"pack": {"description": "Chicken UI kit", "min_format": PACK_FORMAT, "max_format": PACK_FORMAT}}))
        for path in sorted(files):
            archive.writestr(path, files[path])
    assets = OUT / "nexo"
    for path, data in files.items():
        target = assets / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    print(f"{pack} {pack.stat().st_size // 1024} KB, {len(providers)} providers, {len(icon_table)} icons, next char {hex(next_char)}")


build()
