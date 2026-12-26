#!/usr/bin/env python3
"""Generate consistent Chutki Store branding assets for Android and Windows builds."""
from __future__ import annotations

import argparse
from pathlib import Path

from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}


def open_square_icon(source: Path, size: int = 256) -> Image.Image:
    if not source.is_file():
        raise FileNotFoundError(f"Store icon source is missing: {source}")
    image = Image.open(source).convert("RGBA")
    image = ImageOps.fit(image, (size, size), method=Image.Resampling.LANCZOS)
    return image


def save_png(image: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, format="PNG", optimize=True)


def prepare_android(root: Path, icon: Image.Image) -> None:
    assets = root / "pc" / "assets"
    wordmark_path = assets / "chutki-store-wordmark.png"
    if not wordmark_path.is_file():
        raise FileNotFoundError(f"Store wordmark source is missing: {wordmark_path}")

    drawable = root / "app" / "src" / "main" / "res" / "drawable-nodpi"
    wordmark = Image.open(wordmark_path).convert("RGBA")
    save_png(wordmark, drawable / "chutki_store_wordmark.png")

    # Adaptive icons reserve the outer area for system masks; keep the full logo
    # within the central safe region and use a white background to match the art.
    adaptive = Image.new("RGBA", (256, 256), (255, 255, 255, 255))
    safe_icon = icon.resize((164, 164), Image.Resampling.LANCZOS)
    adaptive.alpha_composite(safe_icon, ((256 - 164) // 2, (256 - 164) // 2))
    save_png(adaptive, drawable / "chutki_store_adaptive_foreground.png")

    for density, pixels in DENSITIES.items():
        folder = root / "app" / "src" / "main" / "res" / f"mipmap-{density}"
        launcher = icon.resize((pixels, pixels), Image.Resampling.LANCZOS).convert("RGB")
        save_png(launcher, folder / "ic_launcher.png")
        save_png(launcher, folder / "ic_launcher_round.png")


def prepare_desktop(root: Path, icon: Image.Image) -> None:
    assets = root / "pc" / "assets"
    # Electron Builder requires a Windows .ico source containing a 256x256 frame.
    save_png(icon.convert("RGB"), assets / "chutki-store-icon.png")
    icon.save(
        assets / "chutki-store.ico",
        format="ICO",
        sizes=[(256, 256), (128, 128), (64, 64), (48, 48), (32, 32), (16, 16)],
    )
    generated = Image.open(assets / "chutki-store.ico")
    if (256, 256) not in generated.ico.sizes():
        raise RuntimeError("Generated Windows icon does not contain a 256x256 frame.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT, help="Repository root (defaults to this script's parent).")
    parser.add_argument("--android", action="store_true", help="Generate Android wordmark and launcher resources.")
    parser.add_argument("--desktop", action="store_true", help="Generate the 256px Windows icon and desktop PNG.")
    args = parser.parse_args()
    if not args.android and not args.desktop:
        parser.error("Choose --android, --desktop, or both.")

    root = args.root.resolve()
    icon_source = root / "pc" / "assets" / "chutki-store-icon.png"
    icon = open_square_icon(icon_source, 256)
    if args.desktop:
        prepare_desktop(root, icon)
    if args.android:
        prepare_android(root, icon)
    print("Chutki Store branding assets prepared.")


if __name__ == "__main__":
    main()
