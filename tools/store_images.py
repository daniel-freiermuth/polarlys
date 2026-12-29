#!/usr/bin/env python3
"""Renders the store icon and feature graphics under fastlane/metadata/android from the launcher icon's vector
drawables. Needs rsvg-convert. Run from the repository root.
"""
import pathlib
import re
import subprocess

ROOT = pathlib.Path(__file__).resolve().parent.parent
DRAWABLES = ROOT / "app/src/main/res/drawable"
STORE = ROOT / "fastlane/metadata/android"
CLAIMS = {
    "en-US": "Know when to look up",
    "da-DK": "Vid, hvornår du skal kigge op",
    "de-DE": "Wissen, wann du hochschauen solltest",
    "fi-FI": "Tiedä, milloin katsoa ylös",
    "nb-NO": "Vit når du bør se opp",
    "sv-SE": "Vet när du ska titta upp",
}


def color(argb):
    """`#AARRGGBB` as SVG colour and opacity."""
    return "#" + argb[3:], int(argb[1:3], 16) / 255


def shapes(name):
    """The paths of a drawable as SVG elements, with their gradients."""
    out = []
    xml = (DRAWABLES / f"{name}.xml").read_text()
    for number, path in enumerate(re.findall(r"<path[^>]*/>|<path.*?</path>", xml, re.S)):
        attribute = lambda key: re.search(rf'android:{key}="([^"]*)"', path).group(1)
        if "<gradient" not in path:
            fill, opacity = color(attribute("fillColor"))
            out.append(f'<path d="{attribute("pathData")}" fill="{fill}" fill-opacity="{opacity:.3f}"/>')
            continue
        stops = "".join(
            '<stop offset="{}" stop-color="{}" stop-opacity="{:.3f}"/>'.format(offset, *color(argb))
            for argb, offset in re.findall(r'android:color="([^"]*)" android:offset="([^"]*)"', path)
        )
        out.append(
            f'<linearGradient id="{name}{number}" gradientUnits="userSpaceOnUse" x1="{attribute("startX")}" '
            f'y1="{attribute("startY")}" x2="{attribute("endX")}" y2="{attribute("endY")}">{stops}</linearGradient>'
            f'<path d="{attribute("pathData")}" fill="url(#{name}{number})"/>'
        )
    return "".join(out)


def render(svg, width, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(["rsvg-convert", "-w", str(width), "-o", str(target)], input=svg.encode(), check=True)


background, foreground = shapes("ic_launcher_background"), shapes("ic_launcher_foreground")
title = re.search(r'name="app_name">([^<]*)', (ROOT / "app/src/main/res/values/strings.xml").read_text()).group(1)
for language, claim in CLAIMS.items():
    images = STORE / language / "images"
    # The part of the 108 x 108 canvas that launchers show.
    render(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72">{background}{foreground}</svg>',
        512,
        images / "icon.png",
    )
    render(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 500">'
        f'<g transform="scale(9.482 4.63)">{background}</g><g transform="translate(-40 -60) scale(10.4 6.6)">{foreground}</g>'
        f'<g font-family="sans-serif" fill="#fff" text-anchor="middle"><text x="512" y="92" font-size="72" '
        f'font-weight="bold">{title}</text><text x="512" y="142" font-size="30">{claim}</text></g></svg>',
        1024,
        images / "featureGraphic.png",
    )
