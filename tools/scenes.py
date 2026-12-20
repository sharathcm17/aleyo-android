"""Draws the home page pictures in tall phone shape from the desktop app's scene code.

Usage: python3 tools/scenes.py PATH/TO/desktop/ui/index.html
Needs playwright with a Chromium browser, and ImageMagick.
"""
import pathlib
import subprocess
import sys

from playwright.sync_api import sync_playwright

OUT = pathlib.Path(__file__).parent.parent / "app/src/main/res/drawable-nodpi"
LEFT = {"wander": 850, "lake": 180, "dunes": 760, "night": 960}  # Which part of the wide scene to show.
EXTRA = 333  # Sky added above the wide scene.

page_source = pathlib.Path(sys.argv[1]).read_text()
code = page_source[page_source.index("const SCENES ="):page_source.index("let picture =")]
code = code.replace("(r() * low).toFixed(0)", f"(r() * (low + {EXTRA}) - {EXTRA}).toFixed(0)")
code = code.replace('<rect width="1600" height="1000" fill="\'', f'<rect y="-{EXTRA}" width="1600" height="{1000 + EXTRA}" fill="\'')

with sync_playwright() as p:
    browser = p.chromium.launch(executable_path="/usr/bin/google-chrome", args=["--no-sandbox"])
    page = browser.new_page(viewport={"width": 1080, "height": 2400})
    page.set_content("<style>body{margin:0}svg{display:block;width:1080px;height:2400px}</style><div></div>")
    page.add_script_tag(content=code)
    for name, left in LEFT.items():
        for dark in ([True] if name == "night" else [False, True]):
            page.evaluate("([n, d, v]) => { document.querySelector('div').innerHTML = scene(n, d); document.querySelector('svg').setAttribute('viewBox', v); }",
                          [name, dark, f"{left} -{EXTRA} 600 {1000 + EXTRA}"])
            page.screenshot(path="/tmp/scene.png")
            file = f"{name}_{'night' if dark else 'day'}" if name != "night" else "night_sky"
            subprocess.run(["convert", "/tmp/scene.png", "-quality", "90", str(OUT / f"scene_{file}.webp")], check=True)
    browser.close()
