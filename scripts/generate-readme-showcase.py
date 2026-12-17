from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "docs" / "assets" / "img" / "readme"
OUTPUT = ASSETS / "lyra-product-showcase.png"

WIDTH, HEIGHT = 2600, 1940
BACKGROUND = (8, 9, 15)
IVORY = (245, 240, 231)
MUTED = (166, 173, 187)
BRONZE = (208, 169, 110)
EDGE = (46, 51, 64)

FONT_SANS = ROOT / "app" / "src" / "main" / "res" / "font" / "plus_jakarta_sans.ttf"
FONT_SERIF = ROOT / "app" / "src" / "main" / "res" / "font" / "newsreader.ttf"
FONT_MONO = ROOT / "app" / "src" / "main" / "res" / "font" / "jetbrains_mono.ttf"


def read_version_name() -> str:
    props = ROOT / "version.properties"
    if props.is_file():
        for raw in props.read_text(encoding="utf-8").splitlines():
            if raw.startswith("versionName="):
                return raw.split("=", 1)[1].strip()
    return "1.0.0"


def font(path: Path, size: int, variation: int | None = None) -> ImageFont.FreeTypeFont:
    loaded = ImageFont.truetype(str(path), size)
    if variation is not None and hasattr(loaded, "set_variation_by_axes"):
        try:
            loaded.set_variation_by_axes([variation])
        except Exception:
            pass
    return loaded


def tracked_text(
    draw: ImageDraw.ImageDraw,
    xy: tuple[int, int],
    text: str,
    typeface: ImageFont.FreeTypeFont,
    fill: tuple[int, int, int],
    tracking: int = 3,
) -> None:
    x, y = xy
    for character in text:
        draw.text((x, y), character, font=typeface, fill=fill)
        x += draw.textlength(character, font=typeface) + tracking


def draw_lyra_wordmark(draw: ImageDraw.ImageDraw, x: int, y: int) -> None:
    letters = (
        ("10000", "10000", "10000", "10000", "10000", "10000", "11111"),
        ("10001", "10001", "01010", "00100", "00100", "00100", "00100"),
        ("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
        ("00100", "01010", "10001", "11111", "10001", "10001", "10001"),
    )
    step, radius = 10, 2
    for letter_index, rows in enumerate(letters):
        for row_index, row in enumerate(rows):
            for column_index, pixel in enumerate(row):
                if pixel == "1":
                    px = x + letter_index * 62 + column_index * step
                    py = y + row_index * step
                    draw.ellipse((px - radius, py - radius, px + radius, py + radius), fill=IVORY)


def rounded_capture(image: Image.Image, size: tuple[int, int], radius: int) -> Image.Image:
    opened = Image.open(image).convert("RGB").resize(size, Image.Resampling.LANCZOS)
    mask = Image.new("L", size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size[0] - 1, size[1] - 1), radius=radius, fill=255)
    result = Image.new("RGBA", size, (0, 0, 0, 0))
    result.paste(opened, (0, 0), mask)
    return result


def paste_phone(
    canvas: Image.Image,
    source: Path,
    x: int,
    y: int,
    width: int,
    height: int,
) -> None:
    pad = 11
    frame_box = (x - pad, y - pad, x + width + pad, y + height + pad)
    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        (frame_box[0], frame_box[1] + 20, frame_box[2], frame_box[3] + 20),
        radius=44,
        fill=(0, 0, 0, 190),
    )
    canvas.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(26)))
    draw = ImageDraw.Draw(canvas)
    draw.rounded_rectangle(frame_box, radius=44, fill=(17, 20, 28), outline=EDGE, width=3)
    capture = rounded_capture(source, (width, height), 32)
    canvas.alpha_composite(capture, (x, y))


def main() -> None:
    version = read_version_name()
    sources = {
        "listen": ASSETS / "screens" / "listen.png",
        "discover": ASSETS / "screens" / "discover.png",
        "jam": ASSETS / "screens" / "jam.png",
        "player": ASSETS / "screens" / "player.png",
    }
    for path in sources.values():
        if not path.is_file():
            raise SystemExit(f"Missing selected screenshot: {path}")

    canvas = Image.new("RGBA", (WIDTH, HEIGHT), (*BACKGROUND, 255))
    ambient = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ambient_draw = ImageDraw.Draw(ambient)
    ambient_draw.ellipse((760, 510, 1880, 1610), fill=(208, 169, 110, 28))
    canvas.alpha_composite(ambient.filter(ImageFilter.GaussianBlur(180)))

    draw = ImageDraw.Draw(canvas)
    draw_lyra_wordmark(draw, 124, 91)
    tracked_text(draw, (2050, 93), f"ANDROID MUSIC · {version}", font(FONT_MONO, 20, 500), MUTED, 3)
    draw.line((124, 171, WIDTH - 124, 171), fill=EDGE, width=2)

    tracked_text(draw, (124, 215), "LISTEN YOUR RHYTHM ANYWHERE", font(FONT_MONO, 19, 500), BRONZE, 4)
    draw.text((124, 255), "Your music. Nothing else.", font=font(FONT_SERIF, 74, 600), fill=IVORY)
    draw.text(
        (124, 350),
        "Spotify catalog · YouTube Music playback · Local files · Local Jam",
        font=font(FONT_SANS, 27, 400),
        fill=MUTED,
    )

    screen_width = 500
    screen_heights = {}
    for name, source in sources.items():
        with Image.open(source) as capture:
            screen_heights[name] = round(screen_width * capture.height / capture.width)
    screen_y = 458
    gap = 48
    row_width = screen_width * len(sources) + gap * (len(sources) - 1)
    start_x = (WIDTH - row_width) // 2
    captions = (
        ("LISTEN", "Editorial deck and personal picks"),
        ("DISCOVER", "Catalog exploration and podcasts"),
        ("LYRA JAM", "Local Wi-Fi and hotspot sync"),
        ("NOW PLAYING", "Artwork palette and live lyrics"),
    )
    for index, (name, (title, subtitle)) in enumerate(zip(sources, captions), start=1):
        x = start_x + (index - 1) * (screen_width + gap)
        paste_phone(canvas, sources[name], x, screen_y, screen_width, screen_heights[name])
        caption_y = screen_y + screen_heights[name] + 30
        tracked_text(draw, (x, caption_y), f"0{index}  /  {title}", font(FONT_MONO, 17, 500), BRONZE, 2)
        draw.text((x, caption_y + 34), subtitle, font=font(FONT_SANS, 20, 400), fill=IVORY)

    footer_y = HEIGHT - 57
    draw.line((124, footer_y - 28, WIDTH - 124, footer_y - 28), fill=EDGE, width=2)
    tracked_text(draw, (124, footer_y), "LYRA  /  OPEN SOURCE  /  ANDROID 8+", font(FONT_MONO, 17, 500), MUTED, 3)
    tracked_text(draw, (2174, footer_y), f"V{version}", font(FONT_MONO, 17, 500), MUTED, 3)

    ASSETS.mkdir(parents=True, exist_ok=True)
    canvas.convert("RGB").save(OUTPUT, optimize=True)
    print(f"Wrote {OUTPUT}")


if __name__ == "__main__":
    main()
