"""Draw a schematic from structured figure coordinates without running model code."""
import re
from pathlib import Path

from PIL import Image, ImageDraw

from app.core.logger import logger

SIZE = 600
MARGIN = 85


def _render(layout, destination):
    points = layout.get("points")
    segments = layout.get("segments", [])
    circles = layout.get("circles", [])
    if (not isinstance(points, list) or not 2 <= len(points) <= 40
            or not isinstance(segments, list) or len(segments) > 80
            or not isinstance(circles, list) or len(circles) > 12
            or not (segments or circles)):
        return False

    positions = []
    labels = []
    for item in points:
        if not isinstance(item, list) or len(item) != 3:
            return False
        x, y, label = item
        if (type(x) not in (int, float) or type(y) not in (int, float)
                or not (0 <= x <= 1 and 0 <= y <= 1)
                or not isinstance(label, str) or not re.fullmatch(r"[A-Za-z0-9']{0,8}", label)):
            return False
        positions.append((MARGIN + x * (SIZE - 2 * MARGIN), MARGIN + y * (SIZE - 2 * MARGIN)))
        labels.append(label)

    image = Image.new("RGB", (SIZE, SIZE), "white")
    draw = ImageDraw.Draw(image)
    ink = "#165996"
    for items, circle in ((segments, False), (circles, True)):
        for edge in items:
            if (not isinstance(edge, list) or len(edge) != 2
                    or any(type(index) is not int or not 0 <= index < len(points) for index in edge)):
                return False
            a, b = (positions[index] for index in edge)
            if a == b:
                return False
            if circle:
                radius = ((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2) ** 0.5
                if not (0 < a[0] - radius and a[0] + radius < SIZE
                        and 30 < a[1] - radius and a[1] + radius < SIZE):
                    return False
                draw.ellipse((a[0] - radius, a[1] - radius, a[0] + radius, a[1] + radius), outline=ink, width=3)
            else:
                draw.line((a, b), fill=ink, width=3)
    for (x, y), label in zip(positions, labels):
        if label:
            draw.ellipse((x - 3, y - 3, x + 3, y + 3), fill=ink)
            draw.text((x + 6, y + 4), label, fill=ink)
    draw.text((12, 12), "Redrawn schematic - not to scale", fill="#555555")
    image.save(destination)
    return True


def redraw_missing_figures(questions, service, make_directory):
    directory = None
    for index, question in enumerate(questions, 1):
        description = question.get("figure_description")
        existing = question.get("figure_paths") or []
        if (not description or question.get("table_expected")
                or any(path != question.get("crop_path") for path in existing)):
            continue
        try:
            layout = service.describe_figure_layout(description)
            if not layout:
                continue
            if directory is None:
                directory = Path(make_directory())
            destination = directory / f"redrawn_{index}.png"
            if _render(layout, destination):
                question["figure_paths"] = [*existing, str(destination)]
                question["figure_redrawn"] = True
        except Exception as error:
            logger.warning("图形重绘失败，题号=%s，原因=%s", question.get("number"), type(error).__name__)
