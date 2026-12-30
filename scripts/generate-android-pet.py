"""Extract the animated layers from the same source as generate-android-logo.py (Pillow)."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "android/app/src/main/res/drawable-nodpi"
art = Image.open(ROOT / "design/brand/codex-pocket-logo.png").convert("RGBA")
if art.size != (1254, 1254):
    raise ValueError("原画尺寸已变，请重新对齐口袋猫轮廓。")


def trace(*segments):
    """Polygon of line and cubic Bézier segments in the original illustration."""
    points = [segments[0]]
    for seg in segments[1:]:
        if len(seg) == 2:
            points.append(seg)
        else:
            x, y = points[-1]
            a, b, c, d, e, f = seg
            for i in range(1, 33):
                t = i / 32
                s = 1 - t
                points.append((s**3*x+3*t*s*s*a+3*t*t*s*c+t**3*e,
                               s**3*y+3*t*s*s*b+3*t*t*s*d+t**3*f))
    return points


def layer(points):
    mask = Image.new("L", art.size)
    ImageDraw.Draw(mask).polygon(points, fill=255)
    return Image.composite(art, Image.new("RGBA", art.size), mask)


def export(name, image, rect=None):
    cropped = image.crop(rect) if rect else image
    size = tuple(round(v / 2) for v in cropped.size)
    cropped.resize(size, Image.Resampling.LANCZOS).save(OUT / f"pet_{name}.webp", lossless=True, method=6)


head = layer(trace(
    (95, 290), (100, 270, 251, 238, 400, 235), (469, 192), (485, 175), (481, 185),
    (508, 172), (547, 100, 593, 40, 632, 0), (734, 0),
    (760, 39, 792, 88, 807, 158), (811, 149), (825, 207), (830, 195),
    (837, 211, 837, 230, 831, 242), (839, 234), (835, 257),
    (854, 258, 864, 257, 880, 244), (866, 271), (881, 261), (863, 282),
    (889, 287, 916, 285, 935, 271), (912, 302), (946, 291), (925, 344),
    (957, 327), (928, 365), (946, 360), (915, 399), (945, 389), (904, 422),
    (935, 412), (886, 453), (918, 438), (882, 462), (832, 463, 781, 497, 775, 551),
    (714, 555, 662, 586, 594, 600), (578, 512, 405, 578, 393, 657),
    (374, 657), (384, 642), (348, 655), (357, 638), (313, 646), (331, 629),
    (299, 631), (316, 616), (279, 606), (297, 604), (273, 596), (304, 574),
    (278, 579), (306, 551), (282, 558), (301, 526), (262, 521), (285, 512),
    (237, 499), (253, 494), (209, 465), (214, 465), (155, 422, 92, 326, 95, 290)))
# The adaptive icon crops the ear tip and the lower jaw. Complete just the
# occluded edges so a nod or raised paw never exposes the background.
face = Image.new("RGBA", (art.width, art.height + 48))
face.paste(head, (0, 48))
for y in range(48):
    r = (1 - ((48-y)/48)**1.45)**.55
    width = max(1, round(102*r))
    face.paste(head.crop((632, 0, 734, 1)).resize((width, 1)), (683-width//2, y))
for x in range(380, 890):
    y = next((y for y in range(660, 440, -1) if head.getpixel((x, y))[3]), None)
    if y is not None:
        color = (218, 207, 220)
        stop = max(y, int(689 - .252*(x-380)))
        ImageDraw.Draw(face).line((x, y+48, x, stop+48), color)
export("face", face, (90, 0, 962, 744))

cloak = layer(trace(
    (278, 260), (424, 141, 461, 117, 486, 120), (512, 121, 561, 150, 568, 147),
    (947, 467), (1020, 469, 1020, 511, 1010, 535), (790, 961), (425, 1049),
    (220, 1078, 110, 1054, 56, 933), (35, 905), (107, 900),
    (99, 807, 154, 830, 233, 777), (142, 729, 167, 638, 215, 542),
    (203, 458), (278, 260)))
# Keep the underside of the hood dark as the kitten raises its head.
draw = ImageDraw.Draw(cloak)
draw.polygon(trace((227,451), (483,222), (887,435), (936,477), (970,516),
                   (546,789), (420,646), (273,715), (248,523)), (18,18,46))
export("cloak", cloak, (32, 116, 1028, 1080))
export("left", layer(trace(
    (393, 673), (395, 616, 462, 552, 536, 558), (599, 557, 609, 634, 558, 637),
    (550, 662, 519, 665, 501, 655), (485, 672, 454, 665, 443, 659),
    (423, 677, 397, 685, 393, 673))), (388, 552, 600, 688))
export("right", layer(trace(
    (776, 557), (771, 499, 833, 456, 893, 461), (966, 460, 982, 482, 979, 519),
    (950, 531), (930, 534), (920, 545, 906, 552, 890, 552), (880, 575, 840, 580, 822, 567),
    (798, 582, 777, 570, 776, 557))), (768, 454, 988, 580))


def patch(name, rect, points, strokes):
    # Alternate expressions are small transparent overlays over the actual face.
    img = Image.new("RGBA", art.size)
    mask = Image.new("L", art.size)
    ImageDraw.Draw(mask).polygon(points, fill=255)
    x0, y0, x1, y1 = rect
    for y in range(y0, y1):
        start = (121, 113, 138) if name == "eye" else (249, 233, 229)
        end = (251, 234, 230) if name == "eye" else (246, 228, 224)
        t = min(1, max(0, (y - 278) / 70)) if name == "eye" else (y-y0)/(y1-y0)
        color = tuple(round(a + (b-a)*t) for a,b in zip(start, end))
        ImageDraw.Draw(img).line((x0,y,x1,y),color)
    img.putalpha(mask.filter(ImageFilter.GaussianBlur(5)))
    draw = ImageDraw.Draw(img)
    for stroke in strokes:
        draw.polygon(stroke, (48,25,34))
    export(name, img, rect)


patch("eye", (638, 236, 846, 458), trace(
    (652, 384), (661, 314, 713, 249, 760, 256), (820, 287), (829, 335),
    (812, 421, 758, 445, 697, 442), (666, 409)), [
    trace((677,387), (718,342,775,334,796,354), (784,353), (798,361),
          (754,349,709,398,677,387))])
patch("mouth", (558, 432, 720, 578), trace(
    (567, 502), (600, 491), (635, 454), (701, 448), (700, 532, 687, 563, 629, 564), (581, 532)), [
    trace((593,491), (618,498,625,472,633,464), (644,468,652,482,679,467),
          (665,490,644,489,636,476), (621,503,605,509,593,491))])
# Rectify the original gold lettering and emblem for the miniature laptop lid.
export("cover", art.transform((620, 482), Image.Transform.AFFINE, (.961,.245,444,-.25,.97,700),
                              Image.Resampling.BICUBIC))
