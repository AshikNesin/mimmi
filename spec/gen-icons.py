#!/usr/bin/env python3
"""Generates mobile/android/.../ui/brand/AppIcons.kt from icons.json. Run after editing icons.json."""
import json, os
here = os.path.dirname(os.path.abspath(__file__))
icons = json.load(open(os.path.join(here, "icons.json")))["icons"]
out = os.path.join(here, "..", "mobile", "android", "app", "src", "main", "kotlin", "groot", "mobile", "ui", "brand", "AppIcons.kt")
lines = [
    "// Generated from spec/icons.json by spec/gen-icons.py. Do not edit by hand.",
    "package groot.mobile.ui.brand",
    "",
    "import androidx.compose.ui.graphics.Color",
    "import androidx.compose.ui.graphics.SolidColor",
    "import androidx.compose.ui.graphics.StrokeCap",
    "import androidx.compose.ui.graphics.StrokeJoin",
    "import androidx.compose.ui.graphics.vector.ImageVector",
    "import androidx.compose.ui.graphics.vector.PathParser",
    "import androidx.compose.ui.unit.dp",
    "",
    "/** 24 dp stroke icons with 2 px round strokes (DESIGN.md §10.1); the web app draws the same paths. */",
    "object AppIcons {",
    "    private fun icon(name: String, d: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)",
    "        .addPath(",
    "            pathData = PathParser().parsePathString(d).toNodes(),",
    "            stroke = SolidColor(Color.Black),",
    "            strokeLineWidth = 2f,",
    "            strokeLineCap = StrokeCap.Round,",
    "            strokeLineJoin = StrokeJoin.Round,",
    "        )",
    "        .build()",
    "",
]
for name, d in icons.items():
    lines.append(f'    val {name}: ImageVector by lazy {{ icon("{name}", "{d}") }}')
lines.append("}")
open(out, "w").write("\n".join(lines) + "\n")
print("wrote", out)
