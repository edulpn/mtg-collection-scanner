"""
Compact TCG card scanner stand (ManaBox / Mythic Tools / etc.)
==============================================================

Four flat-printing parts, bolted together with M3x12 SHCS into
Voron-standard M3x5x4 heat-set inserts (5 mm OD, 4 mm long):

    base      - flat plate with raised rails, 4 inserts, tray locators
    upright   - x2, open ladder frame printed face-down, clearance holes only
    shelf     - phone cradle: camera-bump window, side/back stops, 4 inserts
    tray      - removable card bin with a 45 deg funnel lip + finger notch

Layout (looking down, user at the bottom of the picture):

        back
     +--+----------+--+
     |U |   tray   |U |      U = upright, phone shelf bridges across the top.
     |  |  (card)  |  |      Phone lies face-up, top edge toward the back,
     +--+----------+--+      camera bump dropped into the shelf window so the
        front (toss cards in here)     lens sits over the card centre.

All inserts are pressed into faces that are parallel to the print bed, so
every insert hole prints vertically. The only horizontal holes are plain
M3 clearance holes through the upright rungs.

Hardware: 8x M3x5x4 heat-set inserts, 8x M3x12 SHCS (ISO 4762 / DIN 912).

Run:  python card_scanner.py           -> writes STLs + STEP into ./out
"""

import math
import os

import cadquery as cq

# =============================================================================
# PARAMETERS — everything you'd want to tweak lives here (all mm)
# =============================================================================

# --- Card profile ------------------------------------------------------------
# name: (width, length, thickness per card)
CARD_PROFILES = {
    "unsleeved":     (63.0, 88.0, 0.31),
    "perfect_fit":   (64.5, 89.5, 0.40),   # inner sleeve only
    "sleeved":       (66.5, 92.0, 0.55),   # Dragon Shield / KMC Hyper Matte class
    "double_sleeved": (67.5, 93.5, 0.70),
}
CARD = "sleeved"          # which profile the tray is sized for
CARD_CAPACITY = 80        # cards the tray should hold below the funnel lip
CARD_CLEARANCE = 1.0      # per side, card-to-wall gap

# --- Phone -------------------------------------------------------------------
# Measure everything looking at the BACK of the phone, top edge up, with calipers
# from the TOP edge and the LEFT edge. Include your case if you scan with it on
# (then "bump" = the case's camera cut-out / raised lip, whichever is bigger).
#
#   w, l          phone body (short side, long side)
#   bump_*        camera bump/bar bounding box: offset from left & top, size, corner radius
#                 (radius = half the bump height gives a pill/obround window)
#   lens_*        centre of the MAIN (1x) lens, from left & top. None = bump centre.
#
# Preset numbers marked "est." are eyeballed, not measured — check them.
PHONE_PRESETS = {
    # Pixel 10 Pro: body is Google's spec; bar + main lens measured by hand
    "pixel_10_pro": dict(w=72.0, l=152.8,
                         bump_from_left=4.0, bump_from_top=14.0,
                         bump_w=64.0, bump_l=22.0, bump_r=11.0,
                         lens_from_left=28.5, lens_from_top=27.5),
    # iPhone 15/16 Pro class: square plateau top-left (est.)
    "iphone_pro": dict(w=70.6, l=146.6,
                       bump_from_left=5.0, bump_from_top=5.0,
                       bump_w=38.0, bump_l=38.0, bump_r=9.0,
                       lens_from_left=None, lens_from_top=None),
    "custom": dict(w=75.0, l=160.0,
                   bump_from_left=6.0, bump_from_top=8.0,
                   bump_w=40.0, bump_l=25.0, bump_r=5.0,
                   lens_from_left=None, lens_from_top=None),
}
PHONE = "pixel_10_pro"
PHONE_SIDE_CLEARANCE = 1.0   # gap between phone and side stops
PHONE_TOP_CLEARANCE = 0.8    # gap between phone top edge and back stop
BUMP_CLEARANCE = 1.5         # per side around the bump in the shelf window

# --- Geometry ----------------------------------------------------------------
CAMERA_HEIGHT = 140.0     # tray floor (empty) -> underside of phone shelf
MIN_TOSS_GAP = 35.0       # minimum gap between tray lip and shelf underside

# Tray
TRAY_WALL = 1.6
TRAY_FLOOR = 1.6
# Funnel lip: flares out by TRAY_FUNNEL_FLARE per side over TRAY_FUNNEL_H.
# 6 over 9 = faces at ~56 deg from horizontal and ~47 deg along the corner
# edges, so even the corners print without support.
TRAY_FUNNEL_H = 9.0
TRAY_FUNNEL_FLARE = 6.0
TRAY_DEPTH_MARGIN = 4.0   # extra depth above CARD_CAPACITY stack
TRAY_NOTCH_FRAC = 0.45    # front finger notch width as fraction of card width
TRAY_NOTCH_FLOOR = 6.0    # notch bottom height above tray floor
TRAY_GAP = 2.0            # tray flare -> upright inner face

# Frame
UPRIGHT_T = 8.0           # upright thickness (X)
UPRIGHT_STILE = 8.0       # vertical members
UPRIGHT_L = 70.0          # upright length along Y (front-back)
RUNG_H = 8.0              # screw rungs: M3x12 -> 4 mm into the insert
WINDOW_FILLET = 4.0
BASE_T = 4.0
BASE_RAIL_H = 3.0         # raised rail under each upright (insert boss)
BASE_RAIL_W = 10.0
BASE_MARGIN = 6.0         # base plate past the upright outer faces
BASE_WEB = 10.0           # web width around base lightening windows
BASE_FRONT_PAST_PHONE_MID = 25.0  # base reaches this far in front of the phone's CG (anti-tip when tapping the screen)
LOCATOR_H = 3.0           # tray corner locators on the base
LOCATOR_T = 3.0
LOCATOR_LEG = 12.0
LOCATOR_CLEARANCE = 0.4

# Shelf
SHELF_T = 4.0
SHELF_RIB_H = 4.0         # ribs over the uprights (also phone side stops)
SHELF_RIB_W = 10.0        # >= INSERT_D + 2*1.3 wall
SHELF_LIP_W = 4.0         # back stop
SHELF_LIP_H = 4.0
SHELF_FRONT_OVERHANG = 25.0   # phone hangs this far past the shelf front
SHELF_WEB = 7.0
SHELF_POCKET_MAX = 40.0   # max lightening pocket size

# Hardware — Voron standard M3x5x4 insert
INSERT_D = 4.7            # CAD hole for Voron M3x5x4 (5 mm OD knurl); tune to your printer
INSERT_DEPTH = 5.5        # insert length 4 + 1.5 relief
INSERT_CHAMFER = 0.4
M3_CLEAR = 3.4
SCREW_END_INSET = 15.0    # screw centre from each end of an upright

OUT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out")

# =============================================================================
# DERIVED DIMENSIONS
# =============================================================================

card_w, card_l, card_t = CARD_PROFILES[CARD]

# Tray
tray_in_w = card_w + 2 * CARD_CLEARANCE
tray_in_l = card_l + 2 * CARD_CLEARANCE
tray_depth = math.ceil(CARD_CAPACITY * card_t + TRAY_DEPTH_MARGIN)
tray_body_w = tray_in_w + 2 * TRAY_WALL
tray_body_l = tray_in_l + 2 * TRAY_WALL
tray_top_w = tray_body_w + 2 * TRAY_FUNNEL_FLARE
tray_top_l = tray_body_l + 2 * TRAY_FUNNEL_FLARE
tray_h = TRAY_FLOOR + tray_depth + TRAY_FUNNEL_H

# Z reference: z=0 is the table. Card surface (empty tray) is z_card0.
z_base_top = BASE_T
z_rail_top = BASE_T + BASE_RAIL_H
z_card0 = BASE_T + TRAY_FLOOR
z_shelf = z_card0 + CAMERA_HEIGHT          # shelf underside
upright_h = z_shelf - z_rail_top

# Phone placement. The phone lies face-up with its top edge toward +Y, so a
# measurement "from the left" on the back is from the RIGHT edge in assembly
# coordinates. The main lens lands on (0, 0), straight above the card centre.
_ph = PHONE_PRESETS[PHONE]
PHONE_W, PHONE_L = _ph["w"], _ph["l"]
BUMP_W, BUMP_L, BUMP_R = _ph["bump_w"], _ph["bump_l"], _ph["bump_r"]
_lens_left = (_ph["lens_from_left"] if _ph["lens_from_left"] is not None
              else _ph["bump_from_left"] + BUMP_W / 2)
_lens_top = (_ph["lens_from_top"] if _ph["lens_from_top"] is not None
             else _ph["bump_from_top"] + BUMP_L / 2)
# phone-local coords (screen view, origin at bottom-left corner)
bump_cx_phone = PHONE_W - _ph["bump_from_left"] - BUMP_W / 2
bump_cy_phone = PHONE_L - _ph["bump_from_top"] - BUMP_L / 2
lens_x_phone = PHONE_W - _lens_left
lens_y_phone = PHONE_L - _lens_top
phone_x0 = -lens_x_phone
phone_y0 = -lens_y_phone
phone_x1 = phone_x0 + PHONE_W
phone_y1 = phone_y0 + PHONE_L
bump_cx = phone_x0 + bump_cx_phone
bump_cy = phone_y0 + bump_cy_phone

# Upright centre-lines in X: clear the tray flare AND straddle the phone
tray_need = tray_top_w / 2 + TRAY_GAP + UPRIGHT_T / 2
x_left = min(-tray_need, phone_x0 - PHONE_SIDE_CLEARANCE - SHELF_RIB_W / 2)
x_right = max(tray_need, phone_x1 + PHONE_SIDE_CLEARANCE + SHELF_RIB_W / 2)

# Upright extent in Y (centred on the card)
upright_l = UPRIGHT_L
up_y0 = -upright_l / 2
up_y1 = upright_l / 2
screw_ys = [up_y0 + SCREW_END_INSET, up_y1 - SCREW_END_INSET]

# Shelf extent
shelf_x0 = x_left - SHELF_RIB_W / 2
shelf_x1 = x_right + SHELF_RIB_W / 2
lip_y0 = phone_y1 + PHONE_TOP_CLEARANCE
shelf_y1 = max(lip_y0 + SHELF_LIP_W, up_y1)
shelf_y0 = min(phone_y0 + SHELF_FRONT_OVERHANG, up_y0)

# Base extent
base_x0 = x_left - BASE_RAIL_W / 2 - BASE_MARGIN
base_x1 = x_right + BASE_RAIL_W / 2 + BASE_MARGIN
_tray_foot = tray_body_l / 2 + LOCATOR_CLEARANCE + LOCATOR_T
base_y1 = max(up_y1, _tray_foot)
phone_mid_y = (phone_y0 + phone_y1) / 2
base_y0 = min(up_y0, -_tray_foot)
base_y0 = min(base_y0, phone_mid_y - BASE_FRONT_PAST_PHONE_MID)

# =============================================================================
# SANITY CHECKS
# =============================================================================

assert z_shelf - (z_base_top + tray_h) >= MIN_TOSS_GAP, (
    f"Only {z_shelf - (z_base_top + tray_h):.1f} mm between tray lip and shelf; "
    "raise CAMERA_HEIGHT or lower CARD_CAPACITY")
SCREW_L = 12.0            # M3 SHCS length used everywhere
assert SCREW_L - RUNG_H >= 3.5, "screw engages too little of the 4 mm insert"
assert SCREW_L - RUNG_H <= INSERT_DEPTH - 0.5, "screw bottoms out in the insert hole"
assert BASE_T + BASE_RAIL_H >= INSERT_DEPTH + 1.0, "base rail too thin for insert"
assert SHELF_T + SHELF_RIB_H >= INSERT_DEPTH + 1.0, "shelf rib too thin for insert"
assert shelf_y0 <= screw_ys[0] - 6 and shelf_y1 >= screw_ys[1] + 6


# =============================================================================
# HELPERS
# =============================================================================

def box(x0, x1, y0, y1, z0, z1):
    return (cq.Workplane("XY")
            .box(x1 - x0, y1 - y0, z1 - z0, centered=False)
            .translate((x0, y0, z0)))


def rbox(x0, x1, y0, y1, z0, z1, r):
    """Box with filleted vertical edges (for lightening windows)."""
    w, l = x1 - x0, y1 - y0
    r = min(r, w / 2 - 0.01, l / 2 - 0.01)
    return (cq.Workplane("XY")
            .sketch().rect(w, l).vertices().fillet(r).finalize()
            .extrude(z1 - z0)
            .translate(((x0 + x1) / 2, (y0 + y1) / 2, z0)))


def insert_hole(x, y, z_face, down=True):
    """Voron M3x5x4 heat-set hole with entry chamfer, from a face along -Z or +Z."""
    d = INSERT_DEPTH
    c = INSERT_CHAMFER
    if down:
        hole = (cq.Workplane("XY").circle(INSERT_D / 2).extrude(d)
                .translate((x, y, z_face - d)))
        cham = (cq.Workplane("XY").workplane(offset=z_face - c)
                .circle(INSERT_D / 2).workplane(offset=c)
                .circle(INSERT_D / 2 + c).loft().translate((x, y, 0)))
    else:
        hole = (cq.Workplane("XY").circle(INSERT_D / 2).extrude(d)
                .translate((x, y, z_face)))
        cham = (cq.Workplane("XY").workplane(offset=z_face)
                .circle(INSERT_D / 2 + c).workplane(offset=c)
                .circle(INSERT_D / 2).loft().translate((x, y, 0)))
    return hole.union(cham)


def split_range(a, b, max_len, web):
    """Split [a, b] into equal pockets <= max_len separated by `web`."""
    span = b - a
    if span <= 2:
        return []
    n = max(1, math.ceil((span + web) / (max_len + web)))
    size = (span - (n - 1) * web) / n
    return [(a + i * (size + web), a + i * (size + web) + size) for i in range(n)]


# =============================================================================
# PARTS (built in assembly coordinates)
# =============================================================================

def make_tray():
    z0 = z_base_top
    zb = z0 + TRAY_FLOOR + tray_depth          # top of vertical walls
    zt = zb + TRAY_FUNNEL_H                      # top of funnel

    outer = box(-tray_body_w / 2, tray_body_w / 2,
                -tray_body_l / 2, tray_body_l / 2, z0, zb)
    flare_o = (cq.Workplane("XY").workplane(offset=zb)
               .rect(tray_body_w, tray_body_l).workplane(offset=TRAY_FUNNEL_H)
               .rect(tray_top_w, tray_top_l).loft())
    body = outer.union(flare_o)

    cav = box(-tray_in_w / 2, tray_in_w / 2,
              -tray_in_l / 2, tray_in_l / 2, z0 + TRAY_FLOOR, zb + 0.01)
    flare_i = (cq.Workplane("XY").workplane(offset=zb)
               .rect(tray_in_w, tray_in_l).workplane(offset=TRAY_FUNNEL_H)
               .rect(tray_in_w + 2 * TRAY_FUNNEL_FLARE, tray_in_l + 2 * TRAY_FUNNEL_FLARE)
               .loft())
    top_clear = box(-tray_top_w, tray_top_w, -tray_top_l, tray_top_l, zt, zt + 5)
    body = body.cut(cav).cut(flare_i).cut(top_clear)

    # Front finger notch (U shape) through the front wall + flare
    nw = card_w * TRAY_NOTCH_FRAC
    r = nw / 2
    zc = z0 + TRAY_FLOOR + TRAY_NOTCH_FLOOR + r
    yf = -tray_in_l / 2
    notch = box(-r, r, yf - TRAY_WALL - TRAY_FUNNEL_FLARE - 1, yf + 0.5, zc, zt + 1)
    notch = notch.union(
        cq.Workplane("XZ").circle(r).extrude(TRAY_WALL + TRAY_FUNNEL_FLARE + 1.5)
        .translate((0, yf + 0.5, zc)))
    return body.cut(notch)


def make_base():
    base = rbox(base_x0, base_x1, base_y0, base_y1, 0, BASE_T, 6)

    rail_w = BASE_RAIL_W
    for xc in (x_left, x_right):
        base = base.union(box(xc - rail_w / 2, xc + rail_w / 2,
                              up_y0, up_y1, BASE_T, z_rail_top))

    # Lightening window under the tray (tray floor rests on an 8 mm ledge)
    ledge = 8.0
    base = base.cut(rbox(-tray_body_w / 2 + ledge, tray_body_w / 2 - ledge,
                         -tray_body_l / 2 + ledge, tray_body_l / 2 - ledge,
                         -1, BASE_T + 1, WINDOW_FILLET))
    # Front outrigger window(s)
    fy1 = -tray_body_l / 2 - BASE_WEB
    fy0 = base_y0 + BASE_WEB
    fx0 = x_left + rail_w / 2 + BASE_WEB
    fx1 = x_right - rail_w / 2 - BASE_WEB
    if fy1 - fy0 > 10:
        for (a, b) in split_range(fx0, fx1, 60, BASE_WEB):
            base = base.cut(rbox(a, b, fy0, fy1, -1, BASE_T + 1, WINDOW_FILLET))

    # Tray corner locators (L-shaped)
    c = LOCATOR_CLEARANCE
    hx, hy = tray_body_w / 2 + c, tray_body_l / 2 + c
    t, leg = LOCATOR_T, LOCATOR_LEG
    for sx in (-1, 1):
        for sy in (-1, 1):
            xa, ya = sx * hx, sy * hy
            lx = box(min(xa, xa + sx * t), max(xa, xa + sx * t),
                     min(ya - sy * leg, ya + sy * t), max(ya - sy * leg, ya + sy * t),
                     BASE_T, BASE_T + LOCATOR_H)
            ly = box(min(xa - sx * leg, xa + sx * t), max(xa - sx * leg, xa + sx * t),
                     min(ya, ya + sy * t), max(ya, ya + sy * t),
                     BASE_T, BASE_T + LOCATOR_H)
            base = base.union(lx).union(ly)

    for xc in (x_left, x_right):
        for ys in screw_ys:
            base = base.cut(insert_hole(xc, ys, z_rail_top, down=True))
    return base


def make_upright_print():
    """Upright in PRINT orientation: lies on XY, X = assembly Y, Y = assembly Z."""
    L, H, T = upright_l, upright_h, UPRIGHT_T
    part = box(0, L, 0, H, 0, T)

    n_win = 2 if H > 90 else 1
    mid = UPRIGHT_STILE
    win_h = (H - 2 * RUNG_H - (n_win - 1) * mid) / n_win
    assert win_h >= 28, "upright windows too short for an L-key"
    for i in range(n_win):
        y0 = RUNG_H + i * (win_h + mid)
        part = part.cut(rbox(UPRIGHT_STILE, L - UPRIGHT_STILE,
                             y0, y0 + win_h, -1, T + 1, WINDOW_FILLET))

    # Vertical (assembly) M3 clearance holes through the bottom and top rungs
    for ys in screw_ys:
        xl = ys - up_y0
        for (ya, yb) in ((-1, RUNG_H + 1), (H - RUNG_H - 1, H + 1)):
            part = part.cut(cq.Workplane("XZ").circle(M3_CLEAR / 2)
                            .extrude(-(yb - ya)).translate((xl, ya, T / 2)))

    # 1 mm chamfer on the four outer corners
    part = part.edges("|Z").edges(cq.selectors.BoxSelector(
        (-0.1, -0.1, -1), (0.1, H + 0.1, T + 1))).chamfer(1.0)
    part = part.edges("|Z").edges(cq.selectors.BoxSelector(
        (L - 0.1, -0.1, -1), (L + 0.1, H + 0.1, T + 1))).chamfer(1.0)
    return part


def upright_to_assembly(part, xc):
    """Rotate print-oriented upright into place at x = xc."""
    # print X -> asm Y, print Y -> asm Z, print Z -> asm X
    p = part.rotate((0, 0, 0), (1, 0, 0), 90)          # Y->Z, Z->-Y
    p = p.rotate((0, 0, 0), (0, 0, 1), 90)             # X->Y, -Y->X
    return p.translate((xc - UPRIGHT_T / 2, up_y0, z_rail_top))


def make_shelf():
    z0, z1 = z_shelf, z_shelf + SHELF_T
    shelf = rbox(shelf_x0, shelf_x1, shelf_y0, shelf_y1, z0, z1, 4)

    # Ribs over uprights = side stops + stiffeners + insert bosses
    for xc in (x_left, x_right):
        shelf = shelf.union(box(xc - SHELF_RIB_W / 2, xc + SHELF_RIB_W / 2,
                                shelf_y0, shelf_y1, z1, z1 + SHELF_RIB_H))
    # Back stop
    shelf = shelf.union(box(x_left, x_right, lip_y0, lip_y0 + SHELF_LIP_W,
                            z1, z1 + SHELF_LIP_H))

    # Camera bump window
    bwx = BUMP_W / 2 + BUMP_CLEARANCE
    bwy = BUMP_L / 2 + BUMP_CLEARANCE
    shelf = shelf.cut(rbox(bump_cx - bwx, bump_cx + bwx,
                           bump_cy - bwy, bump_cy + bwy, z0 - 1, z1 + 1,
                           BUMP_R + BUMP_CLEARANCE))

    # Lightening pockets forward of the bump window, between the ribs
    px0 = x_left + SHELF_RIB_W / 2 + SHELF_WEB
    px1 = x_right - SHELF_RIB_W / 2 - SHELF_WEB
    py0 = shelf_y0 + SHELF_WEB
    py1 = bump_cy - bwy - SHELF_WEB
    for (a, b) in split_range(px0, px1, SHELF_POCKET_MAX, SHELF_WEB):
        for (c, d) in split_range(py0, py1, SHELF_POCKET_MAX, SHELF_WEB):
            shelf = shelf.cut(rbox(a, b, c, d, z0 - 1, z1 + 1, WINDOW_FILLET))
    # Pockets beside the bump window (whichever side has room)
    for (a, b) in ((px0, bump_cx - bwx - SHELF_WEB), (bump_cx + bwx + SHELF_WEB, px1)):
        if b - a > 12:
            for (c, d) in split_range(bump_cy - bwy, min(bump_cy + bwy, lip_y0 - SHELF_WEB),
                                      SHELF_POCKET_MAX, SHELF_WEB):
                shelf = shelf.cut(rbox(a, b, c, d, z0 - 1, z1 + 1, WINDOW_FILLET))

    # Heat-set inserts pressed in from the underside (bed side when printing)
    for xc in (x_left, x_right):
        for ys in screw_ys:
            shelf = shelf.cut(insert_hole(xc, ys, z0, down=False))
    return shelf


def make_phone_dummy():
    """Phone + bump, for the preview only."""
    pz = z_shelf + SHELF_T
    phone = rbox(phone_x0, phone_x1, phone_y0, phone_y1, pz, pz + 8.5, 9)
    bump = rbox(bump_cx - BUMP_W / 2, bump_cx + BUMP_W / 2,
                bump_cy - BUMP_L / 2, bump_cy + BUMP_L / 2, pz - 3, pz, BUMP_R)
    return phone.union(bump)


def make_card_dummy():
    return rbox(-card_w / 2, card_w / 2, -card_l / 2, card_l / 2,
                z_card0, z_card0 + 0.4, 3)


# =============================================================================
# PRINT ORIENTATION
# =============================================================================

def to_bed(part):
    """Drop a part so its bounding box sits on z=0 centred on the origin."""
    bb = part.val().BoundingBox()
    return part.translate((-(bb.xmin + bb.xmax) / 2, -(bb.ymin + bb.ymax) / 2, -bb.zmin))


def build():
    tray = make_tray()
    base = make_base()
    up_print = make_upright_print()
    shelf = make_shelf()
    return {
        "base": base,
        "tray": tray,
        "upright": up_print,
        "shelf": shelf,
        "upright_left_asm": upright_to_assembly(up_print, x_left),
        "upright_right_asm": upright_to_assembly(up_print, x_right),
    }


def summary(parts):
    print(f"Card profile: {CARD} ({card_w} x {card_l}), capacity {CARD_CAPACITY}")
    print(f"Tray inner {tray_in_w:.1f} x {tray_in_l:.1f}, depth {tray_depth} + funnel {TRAY_FUNNEL_H}")
    print(f"Phone {PHONE}: lens over card centre, bump window "
          f"{BUMP_W + 2 * BUMP_CLEARANCE:.1f} x {BUMP_L + 2 * BUMP_CLEARANCE:.1f}")
    print(f"Camera height {CAMERA_HEIGHT} (tray floor -> shelf underside)")
    print(f"Uprights at x = {x_left:.1f} / {x_right:.1f}, {upright_l:.1f} L x {upright_h:.1f} H")
    print(f"Toss gap above tray lip: {z_shelf - (z_base_top + tray_h):.1f}")
    print(f"Overall footprint: {base_x1 - base_x0:.0f} x {base_y1 - min(base_y0, shelf_y0):.0f}"
          f" x {z_shelf + SHELF_T + SHELF_RIB_H:.0f} mm")
    total = 0
    for name, qty in (("base", 1), ("upright", 2), ("shelf", 1), ("tray", 1)):
        bb = parts[name].val().BoundingBox()
        v = parts[name].val().Volume() / 1000
        total += v * qty
        print(f"  {name:8s} x{qty}  bed {bb.xlen:6.1f} x {bb.ylen:6.1f} x {bb.zlen:5.1f}"
              f"  solid vol {v:5.1f} cm3")
    print(f"  total solid volume {total:.1f} cm3 "
          f"(~{total * 1.07:.0f} g ASA if printed 100% solid; real prints come in lower)")


if __name__ == "__main__":
    os.makedirs(OUT_DIR, exist_ok=True)
    parts = build()

    # Print-oriented STLs. Base, tray and shelf are modelled bed-side down already.
    cq.exporters.export(to_bed(parts["base"]), os.path.join(OUT_DIR, "base.stl"))
    cq.exporters.export(to_bed(parts["tray"]), os.path.join(OUT_DIR, f"tray_{CARD}.stl"))
    cq.exporters.export(to_bed(parts["upright"]), os.path.join(OUT_DIR, "upright_x2.stl"))
    cq.exporters.export(to_bed(parts["shelf"]), os.path.join(OUT_DIR, "shelf.stl"))

    asm = cq.Assembly(name="card_scanner")
    asm.add(parts["base"], name="base", color=cq.Color(0.15, 0.15, 0.17))
    asm.add(parts["upright_left_asm"], name="upright_l", color=cq.Color(0.15, 0.15, 0.17))
    asm.add(parts["upright_right_asm"], name="upright_r", color=cq.Color(0.15, 0.15, 0.17))
    asm.add(parts["shelf"], name="shelf", color=cq.Color(0.85, 0.2, 0.15))
    asm.add(parts["tray"], name="tray", color=cq.Color(0.85, 0.2, 0.15))
    asm.save(os.path.join(OUT_DIR, "card_scanner_assembly.step"))

    summary(parts)
