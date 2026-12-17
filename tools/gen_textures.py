"""Generates TuKuai's pixel-art textures: the card atlas and the table block faces.

Run from the repository root: python3 tools/gen_textures.py
Needs Pillow; without it, PYTHONPATH=tools/minipil python3 tools/gen_textures.py uses a
small stand-in that writes the same pixels. Output goes into common/src/main/resources/assets/tukuai/textures.
The card layout here must match client/CardAtlas.kt.
"""
import math
import os
import random
from PIL import Image

OUT = "common/src/main/resources/assets/tukuai/textures"
CARD_W, CARD_H = 32, 44
COLS = 14
ATLAS_W, ATLAS_H = 512, 2048
UNO_ROW = 6  # UNO cards start on this row of cards, below the icons; see CardArt.UNO_FIRST.
STYLE_ROW = 11  # The other face styles start on this row, 54 cards each; see CardArt.STYLE_FIRST.
TUTU_ROW = 19  # Tutu cards start on this row, after the face styles; see CardArt.TUTU_FIRST.
BLUFF_ROW = 24  # The creeper head of creeper bluff, after the Tutu cards; see CardArt.CREEPER_SIDE.
MAHJONG_ROW = 25  # Mahjong tile faces, characters, dots and bamboo 1-9, then a blank face; see CardArt.MAHJONG_FIRST.
CAVE_ROW = 27  # Cave expedition: the veins, the hazards, the torch, the chest and the emerald; see CardArt.CAVE_FIRST.
MAHJONG_EXTRA_ROW = 29  # More mahjong faces: winds, dragons, the red fives and the flowers; see CardArt.MAHJONG_EXTRA.
EDGE_X, EDGE_Y = 448, 0  # Right of the cards, see CardArt.EDGE_U.
FELT_X, FELT_Y = 464, 0  # The table cloth, tinted when drawn; see CardArt.FELT_U.

RED = (200, 48, 46, 255)
BLACK = (32, 32, 36, 255)
PAPER = (246, 242, 230, 255)
BORDER = (58, 58, 62, 255)
GOLD = (222, 170, 30, 255)
CLEAR = (0, 0, 0, 0)

FONT = {
    "A": ["..#..", ".#.#.", "#...#", "#...#", "#####", "#...#", "#...#"],
    "2": [".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"],
    "3": ["####.", "....#", "....#", ".###.", "....#", "....#", "####."],
    "4": ["...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."],
    "5": ["#####", "#....", "####.", "....#", "....#", "#...#", ".###."],
    "6": [".###.", "#....", "#....", "####.", "#...#", "#...#", ".###."],
    "7": ["#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."],
    "8": [".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."],
    "9": [".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."],
    "0": [".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."],
    "1": [".#.", "##.", ".#.", ".#.", ".#.", ".#.", "###"],
    "J": ["..###", "...#.", "...#.", "...#.", "#..#.", "#..#.", ".##.."],
    "Q": [".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"],
    "K": ["#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"],
    "+": [".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."],
}
SMALL = {
    "J": ["###", "..#", "..#", "#.#", "##."],
    "O": [".#.", "#.#", "#.#", "#.#", ".#."],
    "K": ["#.#", "#.#", "##.", "#.#", "#.#"],
    "E": ["###", "#..", "##.", "#..", "###"],
    "R": ["##.", "#.#", "##.", "#.#", "#.#"],
}
PIPS = {
    "S": ["...#...", "..###..", ".#####.", "#######", "#######", "...#...", "..###.."],
    "H": [".##.##.", "#######", "#######", ".#####.", "..###..", "...#...", "......."],
    "C": ["..###..", "..###..", "##.#.##", "#######", "##.#.##", "...#...", "..###.."],
    "D": ["...#...", "..###..", ".#####.", "#######", ".#####.", "..###..", "...#..."],
}
SUITS = ["S", "H", "C", "D"]  # Same order as Suit in the engine.
RANKS = ["A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K"]  # Same order as Rank.


def put(img, x, y, color):
    if 0 <= x < img.width and 0 <= y < img.height:
        img.putpixel((x, y), color)


def bitmap(img, rows, x, y, color):
    for dy, row in enumerate(rows):
        for dx, ch in enumerate(row):
            if ch == "#":
                put(img, x + dx, y + dy, color)


def text(img, label, x, y, color):
    for ch in label:
        rows = FONT[ch]
        bitmap(img, rows, x, y, color)
        x += len(rows[0]) + 1


def text_width(label):
    return sum(len(FONT[c][0]) + 1 for c in label) - 1


def big_pip(img, suit, cx, cy, r, color):
    """Draws a suit symbol of radius r around (cx, cy) by testing every pixel."""
    for y in range(cy - r - 1, cy + r + 2):
        for x in range(cx - r - 1, cx + r + 2):
            u, v = (x + 0.5 - cx) / r, (y + 0.5 - cy) / r
            inside = False
            if suit == "D":
                inside = abs(u) * 1.25 + abs(v) <= 1.0
            elif suit == "H":
                inside = (math.hypot(u + 0.45, v + 0.35) < 0.52 or math.hypot(u - 0.45, v + 0.35) < 0.52
                          or (v > -0.35 and abs(u) < 0.95 * (1 - (v + 0.35) / 1.3) and v < 0.95))
            elif suit == "S":
                # A heart turned upside down, on a short stem.
                vv = -(v + 0.25)
                inside = (math.hypot(u + 0.45, vv + 0.35) < 0.52 or math.hypot(u - 0.45, vv + 0.35) < 0.52
                          or (vv > -0.35 and abs(u) < 0.95 * (1 - (vv + 0.35) / 1.3) and vv < 0.95))
                inside = inside or (abs(u) < 0.12 + max(0, v - 0.6) * 1.2 and 0.2 < v < 1.0)
            elif suit == "C":
                inside = (math.hypot(u, v + 0.45) < 0.42 or math.hypot(u + 0.47, v + 0.08) < 0.42
                          or math.hypot(u - 0.47, v + 0.08) < 0.42)
                inside = inside or (abs(u) < 0.12 + max(0, v - 0.55) * 0.9 and -0.1 < v < 1.0)
            if inside:
                put(img, x, y, color)


def star(img, cx, cy, r, color, inner=0.45):
    points = []
    for i in range(10):
        a = -math.pi / 2 + i * math.pi / 5
        rad = r if i % 2 == 0 else r * inner
        points.append((cx + rad * math.cos(a), cy + rad * math.sin(a)))
    for y in range(cy - r - 1, cy + r + 2):
        for x in range(cx - r - 1, cx + r + 2):
            if point_in_polygon(x + 0.5, y + 0.5, points):
                put(img, x, y, color)


def point_in_polygon(x, y, pts):
    inside = False
    j = len(pts) - 1
    for i in range(len(pts)):
        xi, yi = pts[i]
        xj, yj = pts[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            inside = not inside
        j = i
    return inside


def blank(fill=PAPER):
    card = Image.new("RGBA", (CARD_W, CARD_H), CLEAR)
    for y in range(CARD_H):
        for x in range(CARD_W):
            corner = (x in (0, CARD_W - 1)) and (y in (0, CARD_H - 1))
            if corner:
                continue
            edge = x in (0, CARD_W - 1) or y in (0, CARD_H - 1)
            card.putpixel((x, y), BORDER if edge else fill)
    for x, y in [(1, 1), (CARD_W - 2, 1), (1, CARD_H - 2), (CARD_W - 2, CARD_H - 2)]:
        card.putpixel((x, y), BORDER)
    return card


def corner(card, label, suit, color):
    w = text_width(label)
    text(card, label, 3 + (5 - w) // 2 if w <= 5 else 2, 3, color)
    bitmap(card, PIPS[suit], 2, 12, color)


# The four-colour style: diamonds blue and clubs green, so no two suits share a colour.
FOUR_COLORS = {"S": BLACK, "H": RED, "D": (36, 92, 204, 255), "C": (28, 136, 60, 255)}


def suit_color(suit, four=False):
    if four:
        return FOUR_COLORS[suit]
    return RED if suit in ("H", "D") else BLACK


def face(rank, suit, four=False):
    card = blank()
    color = suit_color(suit, four)
    corner(card, rank, suit, color)
    if rank in ("J", "Q", "K"):
        for x in range(10, 22):
            put(card, x, 4, GOLD)
            put(card, x, 39, GOLD)
        for y in range(4, 40):
            put(card, 10, y, GOLD)
            put(card, 21, y, GOLD)
        text(card, rank, 14, 8, color)
        big_pip(card, suit, 16, 26, 5, color)
    else:
        big_pip(card, suit, 16, 22, 7 if rank == "A" else 6, color)
    paste_turned_corner(card, 11, 20)
    return card


def large_face(rank, suit):
    """Rank and suit twice the usual size in the top-left corner, the part of a card that shows in a fanned hand."""
    card = blank()
    color = suit_color(suit)
    # Twice the size; a 10 only twice the height, and bold, so it fits the strip a fanned card shows.
    big = [scaled(FONT[ch], 2) if len(rank) == 1 else bold(tall(FONT[ch])) for ch in rank]
    gap = 2 if len(rank) == 1 else 1
    width = sum(len(rows[0]) for rows in big) + gap * (len(big) - 1)
    x = 2 + max(0, (11 - width) // 2)
    for rows in big:
        bitmap(card, rows, x, 3, color)
        x += len(rows[0]) + gap
    bitmap(card, scaled(PIPS[suit], 2), 3, 20, color)
    # The usual small corner, turned around, at the bottom right.
    small = Image.new("RGBA", (CARD_W, CARD_H), CLEAR)
    corner(small, rank, suit, color)
    turned = small.rotate(180)
    for y in range(CARD_H - 20, CARD_H):
        for x in range(CARD_W - 11, CARD_W):
            px = turned.getpixel((x, y))
            if px[3] > 0:
                card.putpixel((x, y), px)
    if rank in ("J", "Q", "K"):
        for y in range(4, 40):
            put(card, 22, y, GOLD)
    return card


def paste_turned_corner(card, w, h):
    """Copies the top-left corner, turned around, into the bottom-right corner."""
    rotated = card.rotate(180)
    for y in range(CARD_H - h, CARD_H):
        for x in range(CARD_W - w, CARD_W):
            px = rotated.getpixel((x, y))
            if px[3] > 0 and px not in (PAPER, BORDER, GOLD):
                card.putpixel((x, y), px)


def joker(red):
    card = blank()
    color = RED if red else BLACK
    for i, ch in enumerate("JOKER"):
        bitmap(card, SMALL[ch], 3, 3 + i * 6, color)
    if red:
        star(card, 17, 22, 8, GOLD)
        star(card, 17, 22, 4, RED, 0.5)
    else:
        star(card, 17, 22, 8, (90, 90, 96, 255))
        star(card, 17, 22, 4, BLACK, 0.5)
    paste_turned_corner(card, 8, 34)
    return card


def back(style):
    rnd = random.Random(style)
    card = blank((250, 250, 250, 255))
    for y in range(3, CARD_H - 3):
        for x in range(3, CARD_W - 3):
            if style == "red":
                c = (172, 34, 40, 255) if (x + y) % 6 and (x - y) % 6 else (120, 18, 26, 255)
            elif style == "blue":
                c = (40, 78, 170, 255) if (x + y) % 6 and (x - y) % 6 else (24, 44, 112, 255)
            elif style == "dirt":
                if y < 9:
                    c = rnd.choice([(96, 160, 56, 255), (84, 142, 48, 255), (110, 176, 64, 255)])
                    if y == 8 and rnd.random() < 0.5:
                        c = (134, 96, 67, 255)
                else:
                    c = rnd.choice([(134, 96, 67, 255), (121, 85, 58, 255), (150, 108, 74, 255), (104, 74, 50, 255)])
            else:  # green felt
                c = (34, 110, 64, 255) if rnd.random() > 0.15 else (28, 96, 54, 255)
            card.putpixel((x, y), c)
    if style in ("red", "blue", "felt"):
        star(card, 16, 22, 6, GOLD)
    return card


# ---- UNO -----------------------------------------------------------------------------------

UNO_COLORS = {  # Same order as UnoColor in the engine.
    "R": (214, 44, 40, 255),
    "Y": (238, 196, 28, 255),
    "G": (58, 158, 62, 255),
    "B": (34, 98, 200, 255),
}
UNO_BLACK = (34, 34, 38, 255)
WHITE = (250, 250, 250, 255)

SKIP = ["..###..", ".##..#.", "#.#...#", "#..#..#", "#...#.#", ".#..##.", "..###.."]
REVERSE = [".....#..", "########", ".....#..", "........", "..#.....", "########", "..#....."]


def scaled(rows, k):
    return ["".join(ch * k for ch in row) for row in rows for _ in range(k)]


def tall(rows):
    return [row for row in rows for _ in range(2)]


def bold(rows):
    """Each pixel also one to its right."""
    return ["".join("#" if ch == "#" or (i > 0 and row[i - 1] == "#") else "." for i, ch in enumerate(row + ".")) for row in rows]


def rotated(rows):
    return [row[::-1] for row in reversed(rows)]


def uno_inside(x, y, a=10.0, b=17.0, angle=math.radians(30)):
    """Inside the tilted oval in the middle of an UNO card."""
    dx, dy = x + 0.5 - 16, y + 0.5 - 22
    u = (dx * math.cos(angle) + dy * math.sin(angle)) / a
    v = (-dx * math.sin(angle) + dy * math.cos(angle)) / b
    return u * u + v * v <= 1


def uno_blank(field, oval):
    """A card with a white margin, a coloured field and a tilted oval; [oval] colours each oval pixel."""
    card = blank(WHITE)
    for y in range(3, CARD_H - 3):
        for x in range(3, CARD_W - 3):
            card.putpixel((x, y), oval(x, y) if uno_inside(x, y) else field)
    return card


def centered(card, rows, color, cy=22):
    bitmap(card, rows, 16 - len(rows[0]) // 2, cy - len(rows) // 2, color)


def corners(card, rows, color):
    """A small symbol in the top-left corner and the same, turned around, in the bottom-right."""
    bitmap(card, rows, 4, 4, color)
    turned = rotated(rows)
    bitmap(card, turned, CARD_W - 4 - len(turned[0]), CARD_H - 4 - len(turned), color)


def label_rows(label):
    """Rows of the 5x7 font for [label], one column apart."""
    rows = [""] * 7
    for i, ch in enumerate(label):
        for r in range(7):
            rows[r] += ("." if i else "") + FONT[ch][r]
    return rows


def big_skip(card, color, cx=16, cy=22, r=7.0):
    """A ring with a slash across it."""
    for y in range(cy - 9, cy + 9):
        for x in range(cx - 9, cx + 9):
            dx, dy = x + 0.5 - cx, y + 0.5 - cy
            d = math.hypot(dx, dy)
            if r - 2.2 <= d <= r or (d < r and abs(dx - dy) < 1.6):
                put(card, x, y, color)


def arrow(card, x_from, x_to, y, color):
    """A thick arrow along a row, pointing from [x_from] to [x_to]."""
    step = 1 if x_to > x_from else -1
    for x in range(x_from, x_to - step * 3, step):
        put(card, x, y, color)
        put(card, x, y + 1, color)
    for k in range(4):
        x = x_to - step * k
        for dy in range(-k, k + 2):
            put(card, x, y + dy, color)


def uno_face(color, kind):
    field = UNO_COLORS[color]
    card = uno_blank(field, lambda x, y: WHITE)
    if kind.isdigit():
        small = label_rows(kind)
        big = scaled(FONT[kind], 2)
    elif kind == "S":
        small = SKIP
        big = None
        big_skip(card, field)
    elif kind == "R":
        small = REVERSE
        big = None
        arrow(card, 9, 23, 17, field)
        arrow(card, 23, 9, 25, field)
    else:  # Draw two
        small = label_rows("+2")
        big = scaled(label_rows("+2"), 2)
    if big:
        centered(card, big, field)
    corners(card, small, WHITE)
    return card


def quarters(x, y):
    """The four colours of a wild card's oval, a quarter each."""
    top = y + 0.5 < 22
    left = x + 0.5 < 16
    return UNO_COLORS["R" if top and left else "B" if top else "Y" if left else "G"]


def uno_wild(draw_four, chosen=None):
    """A wild card; once played, [chosen] fills the oval with the colour that was named."""
    card = uno_blank(UNO_BLACK, (lambda x, y: UNO_COLORS[chosen]) if chosen else quarters)
    if draw_four:
        if chosen:
            centered(card, scaled(label_rows("+4"), 2), WHITE)
        else:
            # Four little cards, one of each colour, fanned out across the oval.
            for i, c in enumerate("BGRY"):
                x0, y0 = 8 + i * 4, 13 + (i % 2) * 5
                for y in range(y0, y0 + 11):
                    for x in range(x0, x0 + 6):
                        edge = x in (x0, x0 + 5) or y in (y0, y0 + 10)
                        card.putpixel((x, y), WHITE if edge else UNO_COLORS[c])
        corners(card, label_rows("+4"), WHITE)
    else:
        for (dx, dy), c in zip([(0, 0), (2, 0), (0, 2), (2, 2)], "RBYG"):
            for y in range(2):
                for x in range(2):
                    put(card, 4 + dx + x, 4 + dy + y, UNO_COLORS[c])
                    put(card, CARD_W - 8 + (2 - dx) + x, CARD_H - 8 + (2 - dy) + y, UNO_COLORS[c])
    return card


def uno_cards():
    """Same order as UnoDeck.FACES, then each wild card with each colour named, see CardArt.uno."""
    cards = []
    for color in UNO_COLORS:
        cards += [uno_face(color, kind) for kind in [str(n) for n in range(10)] + ["S", "R", "+2"]]
    cards += [uno_wild(False), uno_wild(True)]
    for draw_four in (False, True):
        cards += [uno_wild(draw_four, color) for color in UNO_COLORS]
    return cards


# ---- Tutu cards ----------------------------------------------------------------------------

TUTU_COLORS = {  # Same order as TutuColor in the engine.
    "Y": (232, 186, 24, 255),
    "P": (146, 74, 206, 255),
    "B": (40, 104, 206, 255),
    "G": (58, 156, 58, 255),
}
GRASS = [(96, 160, 56, 255), (84, 142, 48, 255), (110, 176, 64, 255)]
DIRT = [(134, 96, 67, 255), (121, 85, 58, 255), (150, 108, 74, 255), (104, 74, 50, 255)]

# 16x16 icons in the middle of the special cards, one letter a colour; "." is see-through.
TUTU_ICONS = {
    "S": (  # A snowball.
        ["................",
         "......####......",
         "....##wwww##....",
         "...#wwwwwwwb#...",
         "..#wwwwwwwwwb#..",
         "..#wwwwwwwwwb#..",
         ".#wwwwwwwwwwbb#.",
         ".#wwwwwwwwwwbb#.",
         ".#wwwwwwwwwbbb#.",
         ".#wwwwwwwwbbbb#.",
         "..#wwwwwwbbbb#..",
         "..#bwwwbbbbbb#..",
         "...#bbbbbbbb#...",
         "....##bbbb##....",
         "......####......",
         "................"],
        {"#": (70, 84, 110, 255), "w": (250, 252, 255, 255), "b": (184, 206, 226, 255)},
    ),
    "R": (  # A trident.
        ["..cc...cc...cc..",
         "..cc...cc...cc..",
         "..cc...cc...cc..",
         "..cc...cc...cc..",
         "..ccc..cc..ccc..",
         "...cccccccccc...",
         "....cccccccc....",
         ".......ss.......",
         ".......ss.......",
         ".......ss.......",
         ".......ss.......",
         ".......ss.......",
         ".......ss.......",
         ".......ss.......",
         ".......dd.......",
         "................"],
        {"c": (64, 196, 180, 255), "s": (46, 120, 112, 255), "d": (30, 70, 66, 255)},
    ),
    "+2": (  # A shovel.
        ["......####......",
         ".....#iiii#.....",
         ".....#iIii#.....",
         ".....#iIii#.....",
         ".....#iiii#.....",
         ".....#iiii#.....",
         "......#ii#......",
         ".......hh.......",
         ".......hh.......",
         ".......hh.......",
         ".......hh.......",
         ".......hh.......",
         ".......hh.......",
         ".....hhhhhh.....",
         ".....hh..hh.....",
         ".....hhhhhh....."],
        {"#": (70, 70, 74, 255), "i": (196, 196, 200, 255), "I": (240, 240, 244, 255), "h": (120, 84, 44, 255)},
    ),
    "L": (  # A bolt of lightning.
        ["..........###...",
         ".........#yy#...",
         "........#yy#....",
         ".......#yy#.....",
         "......#yy#......",
         ".....#yyyyyy#...",
         ".....###yyy#....",
         ".......#yy#.....",
         "......#yy#......",
         ".....#yy#.......",
         "....#yy#........",
         "...#yy#.........",
         "...#y#..........",
         "...##...........",
         "................",
         "................"],
        {"#": (60, 52, 20, 255), "y": (255, 228, 60, 255)},
    ),
    "E": (  # An egg with spots of every colour, since it hatches into any of them.
        ["......####......",
         "....##eeee##....",
         "...#eeeeeeee#...",
         "...#eeyeeeee#...",
         "..#eeyyeeeeee#..",
         "..#eeeeeeppee#..",
         "..#eeeeeeppee#..",
         "..#eebbeeeeee#..",
         "..#eebbeeeeee#..",
         "..#eeeeeeggee#..",
         "..#eeeeeeggee#..",
         "...#eeeeeeee#...",
         "...#eeeeeeee#...",
         "....##eeee##....",
         "......####......",
         "................"],
        {"#": (96, 76, 52, 255), "e": (244, 232, 204, 255), "y": TUTU_COLORS["Y"], "p": TUTU_COLORS["P"],
         "b": TUTU_COLORS["B"], "g": TUTU_COLORS["G"]},
    ),
    "T": (  # The side of a block of TNT.
        ["rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR",
         "wwwwwwwwwwwwwwww",
         "wkkkwkwwkwkkkwww",
         "wwkwwkkwkwwkwwww",
         "wwkwwkwkkwwkwwww",
         "wwkwwkwwkwwkwwww",
         "wwkwwkwwkwwkwwww",
         "wwwwwwwwwwwwwwww",
         "rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR",
         "rrrRrrrRrrrRrrrR"],
        {"r": (214, 52, 40, 255), "R": (150, 30, 24, 255), "w": (238, 238, 232, 255), "k": (30, 30, 30, 255)},
    ),
    "C": (  # A cactus in sand.
        ["......gggg......",
         ".....gGggGg.....",
         "...s.gggggg.s...",
         "....sgGggGgs....",
         ".....gggggg.....",
         "...s.gGggGg.s...",
         "....sggggggs....",
         ".....gGggGg.....",
         "...s.gggggg.s...",
         "....sggggggs....",
         ".....gGggGg.....",
         ".....gggggg.....",
         ".....gggggg.....",
         "...dddddddddd...",
         "..dddddddddddd..",
         "................"],
        {"g": (72, 150, 54, 255), "G": (36, 92, 30, 255), "s": (230, 226, 190, 255), "d": (222, 206, 150, 255)},
    ),
}

# Small marks for the corners, in white.
TUTU_MARKS = {
    "S": [".###.", "#####", "#####", "#####", ".###."],
    "R": ["#.#.#", "#.#.#", "#####", "..#..", "..#..", "..#.."],
    "L": ["..##", ".##.", "####", ".##.", "##..", "#..."],
}


def icon(card, key, x, y, palette=None):
    rows, colors = TUTU_ICONS[key]
    colors = palette or colors
    for dy, row in enumerate(rows):
        for dx, ch in enumerate(row):
            if ch in colors:
                put(card, x + dx, y + dy, colors[ch])


def tutu_blank(field):
    """A card with a white margin around a coloured field, or grass over dirt for a wild card."""
    card = blank(WHITE)
    rnd = random.Random(11)
    for y in range(3, CARD_H - 3):
        for x in range(3, CARD_W - 3):
            if field is None:
                c = rnd.choice(GRASS) if y < 9 else rnd.choice(DIRT)
                if y == 9 and rnd.random() < 0.5:
                    c = GRASS[1]
            else:
                c = field
            card.putpixel((x, y), c)
    return card


def window(card, border, fill, x0=6, y0=12, size=20, thick=1):
    """The square in the middle of a card that the number or the picture sits in."""
    for y in range(y0, y0 + size):
        for x in range(x0, x0 + size):
            edge = min(x - x0, y - y0, x0 + size - 1 - x, y0 + size - 1 - y) < thick
            corner = (x - x0 in (0, size - 1)) and (y - y0 in (0, size - 1))
            if not corner:
                put(card, x, y, border if edge else fill)


def tutu_face(color, kind):
    """A coloured card: [kind] is a number 1..9, or S, R, +2 or L for the specials."""
    field = TUTU_COLORS[color]
    card = tutu_blank(field)
    dark = tuple(v * 3 // 5 for v in field[:3]) + (255,)
    window(card, dark, WHITE)
    if kind.isdigit():
        centered(card, scaled(FONT[kind], 2), field)
        small = label_rows(kind)
    else:
        icon(card, kind, 8, 14)
        small = label_rows("+2") if kind == "+2" else TUTU_MARKS[kind]
    corners(card, small, WHITE)
    return card


def tutu_wild(kind, chosen=None):
    """An egg, TNT or cactus; once played, [chosen] fills its window with the colour named."""
    card = tutu_blank(None)
    if chosen:
        c = TUTU_COLORS[chosen]
        window(card, c, tuple((v + 255 * 2) // 3 for v in c[:3]) + (255,), x0=5, y0=11, size=22, thick=2)
    else:
        window(card, (70, 50, 34, 255), WHITE)
    icon(card, kind, 8, 14)
    for (dx, dy), c in zip([(0, 0), (2, 0), (0, 2), (2, 2)], "YPBG"):
        for y in range(2):
            for x in range(2):
                put(card, 4 + dx + x, 4 + dy + y, TUTU_COLORS[c])
                put(card, CARD_W - 8 + (2 - dx) + x, CARD_H - 8 + (2 - dy) + y, TUTU_COLORS[c])
    return card


def tnt_block(top):
    """A cell whose top 32x32 is the side, or the top, of a little block of TNT for the table."""
    cell = Image.new("RGBA", (CARD_W, CARD_H), CLEAR)
    if top:
        rows = ["rrrrrrrrrrrrrrrr"] + ["r" + "g" * 14 + "r"] * 14 + ["rrrrrrrrrrrrrrrr"]
        rows[7] = "r" + "g" * 6 + "kk" + "g" * 6 + "r"
        rows[8] = rows[7]
        colors = {"r": (214, 52, 40, 255), "g": (190, 186, 176, 255), "k": (40, 36, 34, 255)}
    else:
        rows, colors = TUTU_ICONS["T"]
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            for k in range(4):
                cell.putpixel((x * 2 + k % 2, y * 2 + k // 2), colors[ch])
    return cell


def creeper_block(top):
    """A cell whose top 32x32 is the face, or the top, of the little creeper head on a creeper bluff table."""
    cell = Image.new("RGBA", (CARD_W, CARD_H), CLEAR)
    rnd = random.Random(11 if top else 13)
    face = ["........",
            "........",
            ".kk..kk.",
            ".kk..kk.",
            "...kk...",
            "..kkkk..",
            "..kkkk..",
            "..k..k.."]
    greens = [(94, 196, 80, 255), (70, 170, 60, 255), (118, 214, 100, 255), (52, 140, 46, 255)]
    for y in range(8):
        for x in range(8):
            color = (24, 32, 22, 255) if not top and face[y][x] == "k" else greens[rnd.randrange(len(greens))]
            for k in range(16):
                cell.putpixel((x * 4 + k % 4, y * 4 + k // 4), color)
    return cell


def tutu_cards():
    """Same order as TutuDeck.FACES, then TNT and the cactus with each colour named, then the TNT block; see CardArt.tutu."""
    cards = []
    for color in TUTU_COLORS:
        cards += [tutu_face(color, kind) for kind in [str(n) for n in range(1, 10)] + ["S", "R", "+2", "L"]]
    cards += [tutu_wild(kind) for kind in "ETC"]
    for kind in "TC":
        cards += [tutu_wild(kind, color) for color in TUTU_COLORS]
    cards += [tnt_block(False), tnt_block(True)]
    return cards


def landlord_icon():
    icon = Image.new("RGBA", (16, 16), CLEAR)
    hat = ["................",
           "................",
           "................",
           "......####......",
           ".....######.....",
           "....########....",
           "....########....",
           "...##########...",
           "...##########...",
           "..############..",
           ".##############.",
           "################",
           "################",
           "................",
           "................",
           "................"]
    bitmap(icon, hat, 0, 0, (196, 150, 70, 255))
    for x in range(3, 13):
        put(icon, x, 10, (150, 40, 30, 255))
    return icon


def farmer_icon():
    icon = Image.new("RGBA", (16, 16), CLEAR)
    hat = ["................",
           "................",
           "................",
           "................",
           ".......##.......",
           "......####......",
           ".....######.....",
           "....########....",
           "...##########...",
           "..############..",
           ".##############.",
           "################",
           "................",
           "................",
           "................",
           "................"]
    bitmap(icon, hat, 0, 0, (226, 196, 110, 255))
    return icon


def pixel_icon(rows, palette):
    icon = Image.new("RGBA", (16, 16), CLEAR)
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch in palette:
                put(icon, x, y, palette[ch])
    return icon


def view_table_icon():
    """Top-down green felt card table with oak rim, a red card back and a white face card (2D table view)."""
    rows = [
        "................",
        ".oooooooooooooo.",
        ".oWWWWWWWWWWWWo.",
        ".oWggggggggggWo.",
        ".oWgGGGGGGGGgWo.",
        ".oWgGRRRGGGGgWo.",
        ".oWgGRYRGGGGgWo.",
        ".oWgGRRRpppGgWo.",
        ".oWgGRRRpKpGgWo.",
        ".oWgGGGGpppGgWo.",
        ".oWgGGGGpppGgWo.",
        ".oWggggggggggWo.",
        ".oWWWWWWWWWWWWo.",
        ".oooooooooooooo.",
        "................",
        "................",
    ]
    return pixel_icon(rows, {
        "o": (38, 26, 16, 255),
        "W": (176, 132, 82, 255),
        "g": (52, 108, 52, 255),
        "G": (68, 136, 66, 255),
        "R": (196, 46, 44, 255),
        "Y": (244, 206, 68, 255),
        "p": (248, 246, 238, 255),
        "K": (42, 42, 48, 255),
    })


def view_world_icon():
    """Minecraft-style open eye with emerald-jade iris (3D immersive world view)."""
    rows = [
        "................",
        "................",
        ".....oooooo.....",
        "...ooWWWWWWoo...",
        "..oWWwteetwWWo..",
        ".oWWwtEEEEtwWWo.",
        "oWWwtEehPEetwWWo",
        "oWWwtEpPPPEtwWWo",
        "oWWwtEpPPPEtwWWo",
        "oWWwtEeppEetwWWo",
        ".oWWwtEEEEtwWWo.",
        "..oWWwteetwWWo..",
        "...ooWWWWWWoo...",
        ".....oooooo.....",
        "................",
        "................",
    ]
    return pixel_icon(rows, {
        "o": (26, 22, 18, 255),
        "W": (246, 244, 236, 255),
        "w": (208, 204, 194, 255),
        "t": (32, 124, 92, 255),
        "e": (46, 168, 122, 255),
        "E": (82, 214, 152, 255),
        "p": (24, 48, 42, 255),
        "P": (16, 22, 20, 255),
        "h": (255, 255, 255, 255),
    })


# ---- Mahjong tiles -----------------------------------------------------------------------------

IVORY = (244, 239, 224, 255)
IVORY_EDGE = (214, 206, 186, 255)
MJ_INK = (30, 46, 96, 255)
MJ_RED = (196, 36, 40, 255)
MJ_GREEN = (30, 128, 70, 255)
MJ_GREEN_DARK = (16, 84, 44, 255)
MJ_GREEN_LIGHT = (96, 186, 116, 255)
MJ_BLUE = (34, 78, 160, 255)

# Chinese numerals for the characters suit, 16 wide; see mj_characters.
NUMERALS = {
    1: ["................",
        "................",
        "................",
        "................",
        "################",
        "################",
        "................",
        "................",
        "................",
        "................"],
    2: ["................",
        "..############..",
        "..############..",
        "................",
        "................",
        "................",
        "................",
        "################",
        "################",
        "................"],
    3: [".##############.",
        ".##############.",
        "................",
        "................",
        "...##########...",
        "...##########...",
        "................",
        "................",
        "################",
        "################"],
    4: ["################",
        "##...##..##...##",
        "##...##..##...##",
        "##...##..##...##",
        "##..##...##...##",
        "##.##.....#####.",
        "##............##",
        "##............##",
        "################",
        "################"],
    5: [".##############.",
        ".......##.......",
        ".......##.......",
        "..###########...",
        "......##....##..",
        "......##....##..",
        ".....##.....##..",
        ".....##.....##..",
        "################",
        "################"],
    6: [".......##.......",
        "........##......",
        "################",
        "################",
        "................",
        ".....##...##....",
        "....##.....##...",
        "...##.......##..",
        "..##.........##.",
        ".##...........##"],
    7: [".....##.........",
        ".....##......##.",
        ".....##...####..",
        ".....######.....",
        "#######.........",
        ".....##.........",
        ".....##.........",
        ".....##.......##",
        ".....##.......##",
        "......#########."],
    8: [".....##...##....",
        ".....##...##....",
        ".....##....##...",
        "....##.....##...",
        "....##......##..",
        "...##.......##..",
        "..##.........##.",
        ".##...........##",
        "##............##",
        "................"],
    9: ["....##..........",
        "....##..........",
        "##########......",
        "....##...##.....",
        "....##...##.....",
        "...##....##.....",
        "...##....##.....",
        "..##.....##...##",
        ".##......##...##",
        "##........#####."],
}

# The character 萬 (ten thousand) under each numeral, 18 wide.
WAN = ["...##.......##....",
       "##################",
       "...##.......##....",
       "..................",
       "..##############..",
       "..##....##....##..",
       "..##############..",
       "..##....##....##..",
       "..##############..",
       "........##........",
       ".################.",
       ".##.....##.....##.",
       ".##....##......##.",
       ".##...##..##...##.",
       ".##..##....##..##.",
       ".##.#########..##.",
       ".##............##.",
       ".##..........####."]


def mj_blank():
    """An ivory tile face with a slightly darker rim; the renderer gives it depth."""
    tile = Image.new("RGBA", (CARD_W, CARD_H), IVORY)
    for y in range(CARD_H):
        for x in range(CARD_W):
            if x in (0, CARD_W - 1) or y in (0, CARD_H - 1):
                tile.putpixel((x, y), IVORY_EDGE)
    return tile


def mj_characters(rank):
    tile = mj_blank()
    bitmap(tile, NUMERALS[rank], 8, 5, MJ_INK)
    bitmap(tile, WAN, 7, 20, MJ_RED)
    return tile


def coin(img, cx, cy, r, color):
    """A dot of the dots suit: a ring of colour, an ivory ring, and a centre of colour."""
    for y in range(int(cy - r - 1), int(cy + r + 2)):
        for x in range(int(cx - r - 1), int(cx + r + 2)):
            d = math.hypot(x + 0.5 - cx, y + 0.5 - cy)
            if d <= r:
                if d > r * 0.62 or d < r * 0.3:
                    put(img, x, y, color)


DOT_LAYOUTS = {
    2: [(16, 13, 7, MJ_GREEN), (16, 31, 7, MJ_BLUE)],
    3: [(8.5, 9.5, 5.5, MJ_BLUE), (16, 22, 5.5, MJ_RED), (23.5, 34.5, 5.5, MJ_GREEN)],
    4: [(9.5, 13, 6, MJ_BLUE), (22.5, 13, 6, MJ_GREEN), (9.5, 31, 6, MJ_GREEN), (22.5, 31, 6, MJ_BLUE)],
    5: [(9, 10, 5.5, MJ_BLUE), (23, 10, 5.5, MJ_GREEN), (16, 22, 5.5, MJ_RED), (9, 34, 5.5, MJ_GREEN), (23, 34, 5.5, MJ_BLUE)],
    6: [(10, 9, 5, MJ_GREEN), (22, 9, 5, MJ_GREEN), (10, 22, 5, MJ_RED), (22, 22, 5, MJ_RED), (10, 34, 5, MJ_RED), (22, 34, 5, MJ_RED)],
    7: [(7.5, 7, 4, MJ_GREEN), (16, 11, 4, MJ_GREEN), (24.5, 15, 4, MJ_GREEN),
        (10.5, 25, 4.5, MJ_RED), (21.5, 25, 4.5, MJ_RED), (10.5, 35, 4.5, MJ_RED), (21.5, 35, 4.5, MJ_RED)],
    8: [(10.5, 7, 4.3, MJ_BLUE), (21.5, 7, 4.3, MJ_BLUE), (10.5, 17, 4.3, MJ_BLUE), (21.5, 17, 4.3, MJ_BLUE),
        (10.5, 27, 4.3, MJ_BLUE), (21.5, 27, 4.3, MJ_BLUE), (10.5, 37, 4.3, MJ_BLUE), (21.5, 37, 4.3, MJ_BLUE)],
    9: [(x, y, 4.3, c) for y, c in ((9, MJ_BLUE), (22, MJ_RED), (35, MJ_GREEN)) for x in (7, 16, 25)],
}


def mj_dots(rank):
    tile = mj_blank()
    if rank == 1:
        # One large ornate dot.
        cx, cy = 16, 22
        for y in range(CARD_H):
            for x in range(CARD_W):
                d = math.hypot(x + 0.5 - cx, y + 0.5 - cy)
                if d <= 12:
                    if d > 10.5:
                        put(tile, x, y, MJ_GREEN)
                    elif d > 9 and (int(math.degrees(math.atan2(y + 0.5 - cy, x + 0.5 - cx))) // 30) % 2 == 0:
                        put(tile, x, y, MJ_BLUE)
                    elif 5.5 < d <= 7:
                        put(tile, x, y, MJ_RED)
                    elif d <= 3:
                        put(tile, x, y, MJ_GREEN)
        return tile
    for cx, cy, r, color in DOT_LAYOUTS[rank]:
        coin(tile, cx, cy, r, color)
    return tile


def stick(img, cx, cy, color=None, h=11):
    """One stick of the bamboo suit, 4 wide, centred on (cx, cy), with a node in the middle and at each end."""
    body = color or MJ_GREEN
    dark = MJ_RED if color == MJ_RED else MJ_GREEN_DARK
    light = (236, 120, 110, 255) if color == MJ_RED else MJ_GREEN_LIGHT
    x0 = int(cx) - 2
    y0 = int(cy - h / 2)
    for y in range(y0, y0 + h):
        for dx in range(4):
            c = dark if dx in (0, 3) else (light if dx == 1 else body)
            put(img, x0 + dx, y, c)
    for y in (y0, y0 + h // 2, y0 + h - 1):
        for dx in range(-1, 5):
            put(img, x0 + dx, y, dark)


BAMBOO_LAYOUTS = {
    2: [(16, 12), (16, 32)],
    3: [(16, 12), (10, 32), (22, 32)],
    4: [(10, 12), (22, 12), (10, 32), (22, 32)],
    5: [(8, 12), (24, 12), (16, 22, "r"), (8, 32), (24, 32)],  # The red one stands between the rows.
    6: [(8, 13), (16, 13), (24, 13), (8, 31), (16, 31), (24, 31)],
    7: [(16, 8, "r"), (8, 22), (16, 22), (24, 22), (8, 36), (16, 36), (24, 36)],
    8: [(8, 9), (16, 9), (24, 9), (11, 22), (21, 22), (8, 35), (16, 35), (24, 35)],
    9: [(x, y, "r" if x == 16 else None) for y in (9, 22, 35) for x in (8, 16, 24)],
}


def mj_bird(tile):
    """The one of bamboo: a little green bird."""
    def ellipse(cx, cy, rx, ry, color):
        for y in range(int(cy - ry - 1), int(cy + ry + 2)):
            for x in range(int(cx - rx - 1), int(cx + rx + 2)):
                if ((x + 0.5 - cx) / rx) ** 2 + ((y + 0.5 - cy) / ry) ** 2 <= 1:
                    put(tile, x, y, color)
    # Tail feathers fanning down to the left.
    for i, color in enumerate([MJ_BLUE, MJ_RED, MJ_GREEN_DARK]):
        for k in range(12):
            put(tile, 12 - k + i * 2 - 2, 26 + k // 2 + i * 2, color)
            put(tile, 12 - k + i * 2 - 2, 27 + k // 2 + i * 2, color)
    ellipse(16, 24, 8, 6, MJ_GREEN)
    ellipse(17, 22, 5, 3, MJ_GREEN_LIGHT)
    ellipse(22, 14, 4.5, 4.5, MJ_GREEN)
    put(tile, 23, 13, (255, 255, 255, 255))
    put(tile, 24, 13, (20, 20, 20, 255))
    for k in range(3):
        put(tile, 27 + k, 14, (230, 150, 40, 255))
        put(tile, 27 + k, 15 - (1 if k == 2 else 0), (230, 150, 40, 255))
    # A red crest, and legs.
    for x in (20, 21, 22):
        put(tile, x, 9, MJ_RED)
        put(tile, x + 1, 8, MJ_RED)
    for x in (14, 18):
        for y in range(30, 35):
            put(tile, x, y, MJ_RED)
        put(tile, x + 1, 34, MJ_RED)
        put(tile, x - 1, 34, MJ_RED)


def mj_bamboo(rank):
    tile = mj_blank()
    if rank == 1:
        mj_bird(tile)
        return tile
    for spot in BAMBOO_LAYOUTS[rank]:
        cx, cy = spot[0], spot[1]
        red = len(spot) > 2 and spot[2] == "r"
        stick(tile, cx, cy, MJ_RED if red else None, h=16 if rank in (2, 3, 4, 5, 6) else 11)
    return tile


# Winds and dragons, 16 wide, drawn in strokes two pixels thick.
HONOURS = {
    "east": [".......##.......",
             "################",
             ".......##.......",
             "..############..",
             "..##...##...##..",
             "..############..",
             "..##...##...##..",
             "..############..",
             ".......##.......",
             "......####......",
             ".....######.....",
             "....##.##.##....",
             "...##..##..##...",
             "..##...##...##..",
             ".##....##....##.",
             "##.....##.....##",
             ".......##......."],
    "south": [".......##.......",
              "################",
              ".......##.......",
              ".##############.",
              ".##..........##.",
              ".##..##..##..##.",
              ".##...####...##.",
              ".##..######..##.",
              ".##....##....##.",
              ".##..######..##.",
              ".##....##....##.",
              ".##....##....##.",
              ".##....##..####.",
              ".##........###..",
              "................",
              "................",
              "................"],
    "west": ["################",
             "................",
             ".....##..##.....",
             ".....##..##.....",
             ".##############.",
             ".##..##..##..##.",
             ".##..##..##..##.",
             ".##.##....##.##.",
             ".####......####.",
             ".##..........##.",
             ".##..........##.",
             ".##############.",
             ".##..........##.",
             "................",
             "................",
             "................",
             "................"],
    "north": [".....##...##....",
              ".....##...##....",
              ".....##...##..##",
              ".....##...##.##.",
              ".....##...####..",
              ".######...###...",
              ".....##...##....",
              ".....##...##....",
              ".....##...##....",
              ".....##...##....",
              "...####...##...#",
              ".####.##..##..##",
              "##....##...####.",
              "................",
              "................",
              "................",
              "................"],
    "red": [".......##.......",
            ".......##.......",
            "################",
            "##.....##.....##",
            "##.....##.....##",
            "##.....##.....##",
            "##.....##.....##",
            "################",
            ".......##.......",
            ".......##.......",
            ".......##.......",
            ".......##.......",
            ".......##.......",
            ".......##.......",
            "................",
            "................",
            "................"],
    "green": ["..#..#....#..#..",
              "...##......##...",
              ".##..#....#..##.",
              "##....#..#....##",
              "................",
              "######..######..",
              ".....#..#....#..",
              "######..#....##.",
              "#.......##.......",
              "######...##..##.",
              ".....#....###...",
              ".....#....##....",
              ".....#...####...",
              ".....#..##..##..",
              "...##..##....##.",
              "................",
              "................"],
}


def mj_honour(name, color):
    tile = mj_blank()
    rows = [r[:16].ljust(16, ".") for r in HONOURS[name]]
    while rows and set(rows[-1]) == {"."}:
        rows.pop()
    bitmap(tile, rows, 8, 22 - len(rows) // 2, color)
    return tile


def mj_white():
    """The white dragon: a blue frame on a plain face."""
    tile = mj_blank()
    for y in range(7, 37):
        for x in range(7, 25):
            outer = x in (7, 8, 23, 24) or y in (7, 8, 35, 36)
            inner = (x in (11, 20) and 11 <= y <= 32) or (y in (11, 32) and 11 <= x <= 20)
            if outer or inner:
                put(tile, x, y, MJ_BLUE)
    return tile


def mj_red_five(suit):
    """A red five: the same face as the other fives, all in red."""
    if suit == "m":
        tile = mj_blank()
        bitmap(tile, NUMERALS[5], 8, 5, MJ_RED)
        bitmap(tile, WAN, 7, 20, MJ_RED)
        return tile
    tile = mj_blank()
    if suit == "p":
        for cx, cy, r, _ in DOT_LAYOUTS[5]:
            coin(tile, cx, cy, r, MJ_RED)
        return tile
    for spot in BAMBOO_LAYOUTS[5]:
        stick(tile, spot[0], spot[1], MJ_RED, h=16)
    return tile


FLOWER_INK = {
    "season": MJ_RED,
    "flower": MJ_BLUE,
}


def disc(img, cx, cy, r, color):
    for y in range(int(cy - r - 1), int(cy + r + 2)):
        for x in range(int(cx - r - 1), int(cx + r + 2)):
            if math.hypot(x + 0.5 - cx, y + 0.5 - cy) <= r:
                put(img, x, y, color)


def line(img, x0, y0, x1, y1, color, w=1):
    n = int(math.ceil(max(abs(x1 - x0), abs(y1 - y0), 1)))
    for i in range(n + 1):
        x = x0 + (x1 - x0) * i / n
        y = y0 + (y1 - y0) * i / n
        for dx in range(w):
            for dy in range(w):
                put(img, int(round(x)) + dx, int(round(y)) + dy, color)


def blossom(img, cx, cy, r, petal, heart):
    for k in range(5):
        a = math.radians(k * 72 - 90)
        disc(img, cx + math.cos(a) * r, cy + math.sin(a) * r, r * 0.75, petal)
    disc(img, cx, cy, r * 0.5, heart)


def mj_flower(index):
    """The four seasons, then plum, orchid, bamboo and chrysanthemum, each with its number in the corner."""
    tile = mj_blank()
    season = index < 4
    number = index % 4 + 1
    text(tile, str(number), 3, 3, FLOWER_INK["season" if season else "flower"])
    green = MJ_GREEN
    if index == 0:  # Spring: a sprout with two leaves and a pink bud.
        line(tile, 16, 38, 16, 18, MJ_GREEN_DARK, 2)
        for k in range(8):
            line(tile, 16 - k, 28 - k // 2, 16 - k, 30 - k // 3, green)
            line(tile, 17 + k, 24 - k // 2, 17 + k, 26 - k // 3, green)
        disc(tile, 17, 15, 4, (236, 120, 160, 255))
    elif index == 1:  # Summer: the sun.
        for k in range(12):
            a = math.radians(k * 30)
            line(tile, 16 + math.cos(a) * 9, 23 + math.sin(a) * 9, 16 + math.cos(a) * 13, 23 + math.sin(a) * 13, (236, 150, 30, 255), 1)
        disc(tile, 16, 23, 7, (244, 186, 40, 255))
        disc(tile, 15, 22, 3, (252, 220, 110, 255))
    elif index == 2:  # Autumn: a red leaf on its stem.
        pts = [(16, 10), (19, 17), (26, 15), (22, 23), (27, 28), (19, 28), (16, 34), (13, 28), (5, 28), (10, 23), (6, 15), (13, 17)]
        for y in range(8, 36):
            for x in range(4, 29):
                if point_in_polygon(x + 0.5, y + 0.5, pts):
                    put(tile, x, y, (206, 82, 34, 255))
        line(tile, 16, 14, 16, 39, (130, 50, 24, 255))
    elif index == 3:  # Winter: a snowflake.
        ice = (70, 140, 210, 255)
        for k in range(6):
            a = math.radians(k * 60 + 90)
            ex, ey = 16 + math.cos(a) * 12, 23 + math.sin(a) * 12
            line(tile, 16, 23, ex, ey, ice)
            mx, my = 16 + math.cos(a) * 7, 23 + math.sin(a) * 7
            for side in (-1, 1):
                b = a + side * math.radians(45)
                line(tile, mx, my, mx + math.cos(b) * 4, my + math.sin(b) * 4, ice)
        disc(tile, 16, 23, 2, ice)
    elif index == 4:  # Plum: a dark branch with pink blossoms.
        line(tile, 6, 38, 14, 28, (90, 60, 40, 255), 2)
        line(tile, 14, 28, 24, 12, (90, 60, 40, 255), 2)
        line(tile, 14, 28, 25, 30, (90, 60, 40, 255), 1)
        for cx, cy in ((22, 12), (11, 21), (24, 29)):
            blossom(tile, cx, cy, 3, (236, 140, 170, 255), (200, 50, 80, 255))
    elif index == 5:  # Orchid: long leaves and a purple flower.
        for k, (x1, y1) in enumerate(((5, 14), (27, 18), (10, 10))):
            line(tile, 16, 39, x1, y1, green if k != 1 else MJ_GREEN_DARK)
            line(tile, 17, 39, x1 + 1, y1, green if k != 1 else MJ_GREEN_DARK)
        blossom(tile, 18, 16, 3, (150, 90, 200, 255), (240, 220, 90, 255))
    elif index == 6:  # Bamboo: two stalks with nodes and leaves.
        for x in (11, 20):
            for y in range(8, 40):
                put(tile, x, y, green)
                put(tile, x + 1, y, MJ_GREEN_LIGHT)
                put(tile, x + 2, y, MJ_GREEN_DARK)
            for y in (15, 24, 33):
                line(tile, x - 1, y, x + 3, y, MJ_GREEN_DARK)
        for x0, y0, x1, y1 in ((14, 14, 24, 9), (23, 22, 29, 18), (10, 28, 3, 23)):
            line(tile, x0, y0, x1, y1, MJ_GREEN_DARK)
            line(tile, x0, y0 + 1, x1, y1 + 1, green)
    else:  # Chrysanthemum: a yellow flower of many petals on a stem.
        line(tile, 16, 26, 16, 40, MJ_GREEN_DARK)
        line(tile, 16, 34, 22, 30, green)
        for k in range(16):
            a = math.radians(k * 22.5)
            line(tile, 16, 19, 16 + math.cos(a) * 8, 19 + math.sin(a) * 8, (236, 180, 30, 255))
        disc(tile, 16, 19, 3, (200, 120, 20, 255))
    return tile


def mahjong_extra():
    """Same order as CardArt.MAHJONG_EXTRA: the winds east, south, west, north; the red, green and white dragons; the red fives of characters, dots and bamboo; the eight flowers."""
    tiles = [mj_honour(n, MJ_INK) for n in ("east", "south", "west", "north")]
    tiles += [mj_honour("red", MJ_RED), mj_honour("green", MJ_GREEN), mj_white()]
    tiles += [mj_red_five(s) for s in "mps"]
    tiles += [mj_flower(i) for i in range(8)]
    return tiles


def mahjong_tiles():
    """Same order as Tile.id in the engine: characters, dots, bamboo, each 1 to 9; then a blank face."""
    tiles = [mj_characters(r) for r in range(1, 10)]
    tiles += [mj_dots(r) for r in range(1, 10)]
    tiles += [mj_bamboo(r) for r in range(1, 10)]
    tiles.append(mj_blank())
    return tiles


# ---- Cave expedition -------------------------------------------------------------------------

STONE = [(125, 125, 125, 255), (116, 116, 116, 255), (136, 136, 136, 255), (104, 104, 104, 255)]
ORE_COLORS = {  # Same order as Ore in the engine: a dark and a light speck for each.
    "coal": [(36, 36, 38, 255), (66, 66, 70, 255)],
    "iron": [(196, 150, 116, 255), (226, 192, 160, 255)],
    "gold": [(236, 196, 40, 255), (252, 238, 120, 255)],
    "diamond": [(60, 206, 196, 255), (176, 250, 240, 255)],
}
ORE_VALUES = {"coal": [2, 3, 4, 5], "iron": [6, 7, 8, 9], "gold": [10, 11, 12, 13], "diamond": [14, 15, 16, 17]}
EMERALD = [(23, 168, 72, 255), (64, 214, 110, 255), (150, 246, 176, 255), (12, 110, 46, 255)]

# Where the ore lies in a 16x16 block: "a" a dark speck, "b" a light one.
ORE_SPECKS = [
    "................",
    "..ab.......ba...",
    "..aab.....aab...",
    "...a.......a....",
    "......ab........",
    ".....aab....ab..",
    "......a....aab..",
    "............a...",
    "..ba............",
    ".aab.....ab.....",
    "..a.....aab.....",
    ".........a...ba.",
    "....ab......aab.",
    "...aab.......a..",
    "....a...........",
    "................",
]


def stone_block(seed):
    rnd = random.Random(seed)
    return [[rnd.choice(STONE) for _ in range(16)] for _ in range(16)]


def paste_block(card, block, x0, y0, k):
    """A 16x16 block of colours, each pixel k by k."""
    for y, row in enumerate(block):
        for x, c in enumerate(row):
            if c is None:
                continue
            for dy in range(k):
                for dx in range(k):
                    put(card, x0 + x * k + dx, y0 + y * k + dy, c)


def ore_block(ore):
    block = stone_block(23)
    for y, row in enumerate(ORE_SPECKS):
        for x, ch in enumerate(row):
            if ch in "ab":
                block[y][x] = ORE_COLORS[ore]["ab".index(ch)]
    return block


def outlined_number(card, label, cy, color, shadow=BLACK):
    """[label] in the 5x7 font doubled, centred on the card at height cy, with a dark rim."""
    rows = scaled(label_rows(label), 2)
    x0 = 16 - len(rows[0]) // 2
    y0 = cy - len(rows) // 2
    for dx, dy in [(-1, 0), (1, 0), (0, -1), (0, 1), (1, 1)]:
        bitmap(card, rows, x0 + dx, y0 + dy, shadow)
    bitmap(card, rows, x0, y0, color)


def vein_card(ore, value):
    """A block of [ore] on rock, and what the vein is worth in emeralds under it."""
    card = blank((70, 70, 74, 255))
    rnd = random.Random(31)
    for y in range(2, CARD_H - 2):
        for x in range(2, CARD_W - 2):
            put(card, x, y, rnd.choice(STONE[1:]) if rnd.random() < 0.25 else (84, 84, 88, 255))
    # The block, one block pixel to a card pixel, with a dark rim.
    for y in range(4, 22):
        for x in range(7, 25):
            put(card, x, y, (40, 40, 44, 255))
    paste_block(card, ore_block(ore), 8, 5, 1)
    outlined_number(card, str(value), 32, WHITE)
    return card


def lava_block():
    rnd = random.Random(41)
    shades = [(207, 92, 20, 255), (232, 128, 24, 255), (250, 176, 44, 255), (252, 222, 92, 255), (180, 64, 16, 255)]
    block = []
    for y in range(16):
        row = []
        for x in range(16):
            wave = math.sin(x * 0.8 + y * 0.5) + math.sin(y * 1.1 - x * 0.3)
            row.append(shades[int((wave + 2) / 4 * 4.99)] if rnd.random() > 0.15 else rnd.choice(shades))
        block.append(row)
    return block


def creeper_face_block():
    face = ["........",
            "........",
            ".kk..kk.",
            ".kk..kk.",
            "...kk...",
            "..kkkk..",
            "..kkkk..",
            "..k..k.."]
    rnd = random.Random(13)
    greens = [(94, 196, 80, 255), (70, 170, 60, 255), (118, 214, 100, 255), (52, 140, 46, 255)]
    small = [[(24, 32, 22, 255) if face[y][x] == "k" else rnd.choice(greens) for x in range(8)] for y in range(8)]
    return [[small[y // 2][x // 2] for x in range(16)] for y in range(16)]


def gravel_block():
    rnd = random.Random(53)
    shades = [(130, 122, 118, 255), (108, 100, 98, 255), (152, 144, 140, 255), (88, 80, 78, 255), (124, 104, 92, 255)]
    return [[rnd.choice(shades) for _ in range(16)] for _ in range(16)]


def spider_face_block():
    """A cave spider looking out: dark blue-green with rows of red eyes."""
    face = ["dddddddd",
            "dddddddd",
            "deeddeed",
            "dEEddEEd",
            "dddeeddd",
            "dddEEddd",
            "dmddddmd",
            "dmddddmd"]
    rnd = random.Random(61)
    darks = [(22, 52, 58, 255), (18, 44, 50, 255), (30, 64, 70, 255)]
    colors = {"e": (178, 20, 20, 255), "E": (240, 40, 40, 255), "m": (12, 20, 22, 255)}
    small = [[colors.get(face[y][x]) or rnd.choice(darks) for x in range(8)] for y in range(8)]
    return [[small[y // 2][x // 2] for x in range(16)] for y in range(16)]


HAZARD_BLOCKS = {"lava": lava_block, "creeper": creeper_face_block, "gravel": gravel_block, "spider": spider_face_block}


def hazard_card(hazard):
    """A hazard on a dark red card, with warning stripes along the top and the bottom."""
    card = blank((60, 20, 20, 255))
    for y in range(2, CARD_H - 2):
        for x in range(2, CARD_W - 2):
            stripe = (y < 6 or y > CARD_H - 7) and ((x + y) // 3) % 2 == 0
            put(card, x, y, (236, 196, 40, 255) if stripe else (60, 20, 20, 255))
    for y in range(8, 36):
        for x in range(3, 29):
            put(card, x, y, (24, 10, 10, 255))
    # The block doubled would not fit; it is drawn one and a half times as large by sampling.
    block = HAZARD_BLOCKS[hazard]()
    for y in range(24):
        for x in range(24):
            put(card, 4 + x, 10 + y, block[y * 16 // 24][x * 16 // 24])
    return card


def torch_card():
    """A torch on dark rock: the card that stands before each player still in the cave."""
    card = blank((36, 38, 46, 255))
    rnd = random.Random(71)
    for y in range(2, CARD_H - 2):
        for x in range(2, CARD_W - 2):
            put(card, x, y, rnd.choice([(36, 38, 46, 255), (42, 44, 54, 255), (30, 32, 40, 255)]))
    # The glow around the flame.
    for y in range(2, 26):
        for x in range(2, CARD_W - 2):
            d = math.hypot(x + 0.5 - 16, y + 0.5 - 12)
            if d < 11 and rnd.random() < 1 - d / 11:
                put(card, x, y, (96, 78, 44, 255))
    for y in range(16, 38):
        for x in range(14, 18):
            put(card, x, y, (112, 80, 44, 255) if x < 16 else (86, 60, 34, 255))
    flame = ["..y.", ".yoy", "yowy", "ywwy", ".yy."]
    colors = {"y": (250, 176, 44, 255), "o": (252, 222, 92, 255), "w": (255, 250, 220, 255)}
    for dy, row in enumerate(flame):
        for dx, ch in enumerate(row):
            if ch in colors:
                for k in range(4):
                    put(card, 13 + dx * 2 - 1 + k % 2, 6 + dy * 2 + k // 2, colors[ch])
    return card


def chest_block(top):
    """A cell whose top 32x32 is the front, or the lid, of a chest."""
    cell = Image.new("RGBA", (CARD_W, CARD_H), CLEAR)
    rnd = random.Random(83 if top else 89)
    wood = [(160, 112, 52, 255), (146, 100, 44, 255), (172, 124, 60, 255)]
    rim = (82, 54, 26, 255)
    for y in range(16):
        for x in range(16):
            edge = x in (0, 15) or y in (0, 15) or (not top and y == 6)
            c = rim if edge else rnd.choice(wood)
            if not top and 6 <= x <= 9 and 5 <= y <= 8:
                c = (60, 60, 64, 255) if x in (6, 9) or y in (5, 8) else (200, 200, 206, 255)
            for k in range(4):
                cell.putpixel((x * 2 + k % 2, y * 2 + k // 2), c)
    return cell


def emerald_block():
    """A cell whose top 32x32 is a cut emerald, for the little emeralds on the table and in the screens."""
    cell = Image.new("RGBA", (CARD_W, CARD_H), CLEAR)
    rows = ["....aaaaaaaa....",
            "...abbbbbbbba...",
            "..abccccccccba..",
            ".abccbbbbbbccba.",
            "abccbbbbbbbbccba",
            "abcbbbccccbbbcba",
            "abcbbcccccbbbcba",
            "abcbbccccbbbbcba",
            "abcbbbcccbbbbcba",
            "abcbbbbbbbbbbcba",
            "abccbbbbbbbbccba",
            ".abccbbbbbbccba.",
            "..abccccccccba..",
            "...abbbbbbbba...",
            "....aaaaaaaa....",
            "................"]
    # Solid all over, as a block of emerald, since the table draws it as a little cube.
    colors = {"a": EMERALD[3], "b": EMERALD[0], "c": EMERALD[1], ".": EMERALD[3]}
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            c = colors[ch]
            for k in range(4):
                cell.putpixel((x * 2 + k % 2, y * 2 + k // 2), c)
    return cell


def cave_cards():
    """Same order as CaveDeck.VEINS, then one card of each hazard, the torch, the chest's front and lid, and the emerald."""
    cards = [vein_card(ore, value) for ore in ORE_COLORS for value in ORE_VALUES[ore]]
    cards += [hazard_card(h) for h in HAZARD_BLOCKS]
    cards += [torch_card(), chest_block(False), chest_block(True), emerald_block()]
    return cards


def atlas():
    sheet = Image.new("RGBA", (ATLAS_W, ATLAS_H), CLEAR)
    cards = [face(r, s) for s in SUITS for r in RANKS] + [joker(False), joker(True)]
    cards += [back(s) for s in ("red", "blue", "dirt", "felt")]
    for i, card in enumerate(cards):
        sheet.paste(card, ((i % COLS) * CARD_W, (i // COLS) * CARD_H))
    # Icons sit below the cards.
    icon_y = 5 * CARD_H
    sheet.paste(landlord_icon(), (0, icon_y))
    sheet.paste(farmer_icon(), (16, icon_y))
    sheet.paste(view_table_icon(), (32, icon_y))
    sheet.paste(view_world_icon(), (48, icon_y))
    for i, card in enumerate(uno_cards()):
        sheet.paste(card, ((i % COLS) * CARD_W, (UNO_ROW + i // COLS) * CARD_H))
    # The other face styles, each in the same order as the classic faces.
    styled = [large_face(r, s) for s in SUITS for r in RANKS] + [joker(False), joker(True)]
    styled += [face(r, s, four=True) for s in SUITS for r in RANKS] + [joker(False), joker(True)]
    for i, card in enumerate(styled):
        sheet.paste(card, ((i % COLS) * CARD_W, (STYLE_ROW + i // COLS) * CARD_H))
    for i, card in enumerate(tutu_cards()):
        sheet.paste(card, ((i % COLS) * CARD_W, (TUTU_ROW + i // COLS) * CARD_H))
    for i, card in enumerate([creeper_block(False), creeper_block(True)]):
        sheet.paste(card, (i * CARD_W, BLUFF_ROW * CARD_H))
    for i, tile in enumerate(mahjong_tiles()):
        sheet.paste(tile, ((i % COLS) * CARD_W, (MAHJONG_ROW + i // COLS) * CARD_H))
    for i, card in enumerate(cave_cards()):
        sheet.paste(card, ((i % COLS) * CARD_W, (CAVE_ROW + i // COLS) * CARD_H))
    for i, tile in enumerate(mahjong_extra()):
        sheet.paste(tile, ((i % COLS) * CARD_W, (MAHJONG_EXTRA_ROW + i // COLS) * CARD_H))
    # The paper colour of a card's edges, for cards drawn with thickness on the table.
    for y in range(8):
        for x in range(8):
            sheet.putpixel((EDGE_X + x, EDGE_Y + y), (226, 222, 208, 255))
    sheet.paste(felt(), (FELT_X, FELT_Y))
    return sheet


def felt():
    """Pale cloth with a little noise; the renderer tints it with the dyed colour."""
    tile = Image.new("RGBA", (16, 16))
    rnd = random.Random(3)
    for y in range(16):
        for x in range(16):
            g = 236 + rnd.randint(-14, 8)
            tile.putpixel((x, y), (g, g, g, 255))
    return tile


def table_textures():
    rnd = random.Random(7)
    top = Image.new("RGBA", (16, 16))
    side = Image.new("RGBA", (16, 16))
    planks = [(162, 120, 74), (150, 110, 66), (174, 130, 82), (140, 100, 60)]
    for y in range(16):
        for x in range(16):
            # The top is a wooden rim around a pale area; the felt is drawn over it in the dyed color.
            rim = x < 2 or x > 13 or y < 2 or y > 13
            if rim:
                c = planks[(x + y * 3) % 4] if rnd.random() > 0.2 else planks[0]
            else:
                g = 214 + rnd.randint(-10, 10)
                c = (g, g, g)
            top.putpixel((x, y), c + (255,))
            band = (y // 4) % 2
            c = planks[(x // 4 + band) % 4]
            if y in (0, 15) or x in (0, 15):
                c = (110, 78, 44)
            side.putpixel((x, y), tuple(min(255, max(0, v + rnd.randint(-6, 6))) for v in c) + (255,))
    return top, side


# The average colour of each wood's vanilla planks; the oak table side is recoloured by
# how far each wood is from oak, so every wood keeps the same grain. Keep in step with gen_wood.py.
PLANK_COLORS = {
    "oak": (162, 131, 79),
    "spruce": (115, 85, 49),
    "birch": (192, 175, 121),
    "jungle": (160, 115, 81),
    "acacia": (168, 90, 50),
    "dark_oak": (67, 43, 20),
    "mangrove": (118, 54, 49),
    "cherry": (227, 179, 173),
    "pale_oak": (228, 218, 216),
    "bamboo": (193, 173, 80),
    "crimson": (101, 49, 71),
    "warped": (43, 105, 99),
}


def recolored(side, wood):
    """The oak side of the table in another wood's colour."""
    oak = PLANK_COLORS["oak"]
    target = PLANK_COLORS[wood]
    out = Image.new("RGBA", side.size)
    for y in range(side.height):
        for x in range(side.width):
            r, g, b, a = side.getpixel((x, y))
            c = tuple(min(255, round(v * t / o)) for v, t, o in zip((r, g, b), target, oak))
            out.putpixel((x, y), c + (a,))
    return out


def main():
    os.makedirs(f"{OUT}/gui", exist_ok=True)
    os.makedirs(f"{OUT}/block", exist_ok=True)
    atlas().save(f"{OUT}/gui/cards.png")
    top, side = table_textures()
    top.save(f"{OUT}/block/card_table_top.png")
    side.save(f"{OUT}/block/card_table_side.png")
    for wood in PLANK_COLORS:
        if wood != "oak":
            recolored(side, wood).save(f"{OUT}/block/card_table_side_{wood}.png")


if __name__ == "__main__":
    main()
