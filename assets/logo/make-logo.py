"""Build the nf±diff logo SVGs: Nextflow icon + 'nf±diff' outlined from Mona Sans 600.

Layout mirrors the artboard preview: a flex row, align-items:center, line-height 1,
letter-spacing 0.02em, icon 0.83em square, gap 0.16em, icon translated down 0.045em.
Units: 1em = 100.

Usage: python3 make-logo.py MonaSans-SemiBold.ttf OUTDIR
(needs fontTools and uharfbuzz). Writes inline.svg (text in currentColor, used by
the HTML report and the docs site) and standalone.svg (black text, white in dark
mode; used by the README).
"""
import sys
import uharfbuzz as hb
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

FONT = sys.argv[1]
OUT = sys.argv[2]
TEXT = 'nf±diff'
EM = 100.0
TRACK, ICON, GAP, DY = 0.02, 0.83, 0.16, 0.045

tt = TTFont(FONT)
upm = tt['head'].unitsPerEm
s = EM / upm
os2, hhea = tt['OS/2'], tt['hhea']
if os2.fsSelection & (1 << 7):
    asc, desc = os2.sTypoAscender, -os2.sTypoDescender
else:
    asc, desc = hhea.ascent, -hhea.descent
asc, desc = asc * s, desc * s
# line-height 1: half-leading around the content area; baseline from line-box top.
baseline = (EM + asc - desc) / 2

blob = hb.Blob.from_file_path(FONT)
font = hb.Font(hb.Face(blob))
buf = hb.Buffer()
buf.add_str(TEXT)
buf.guess_segment_properties()
hb.shape(font, buf, {'kern': True, 'liga': False, 'clig': False})

gs = tt.getGlyphSet()
order = tt.getGlyphOrder()
x0 = ICON * EM + GAP * EM
pen = SVGPathPen(gs)
x = x0
n = len(buf.glyph_infos)
for i, (info, pos) in enumerate(zip(buf.glyph_infos, buf.glyph_positions)):
    name = order[info.codepoint]
    # font units -> y-down SVG at baseline
    tp = TransformPen(pen, (s, 0, 0, -s, x + pos.x_offset * s, baseline - pos.y_offset * s))
    gs[name].draw(tp)
    x += pos.x_advance * s
    if i < n - 1:
        x += TRACK * EM
text_d = pen.getCommands()
width = x

# Icon: 251-unit Nextflow mark scaled to ICON em, centred on the line box, nudged by DY.
icon_paths = [
    'M0 47.0195C39.45 49.6394 71.06 81.3272 73.54 120.815H119.61C117.05 55.8589 64.93 3.64245 0 0.942627V47.0195Z',
    'M73.8 131.324C71.18 170.771 39.49 202.379 0 204.859V250.926C64.96 248.366 117.18 196.249 119.88 131.324H73.8Z',
    'M176.201 120.545C178.821 81.0972 210.511 49.4894 250.001 47.0095V0.942627C185.041 3.50245 132.821 55.619 130.121 120.545H176.201Z',
    'M250.001 204.849C210.551 202.229 178.941 170.542 176.461 131.054H130.391C132.951 196.01 185.071 248.226 250.001 250.926V204.849Z',
]
isz = ICON * EM
iy = (EM - isz) / 2 + DY * EM
k = isz / 251.0

# Tight vertical bounds: glyph extents and icon box.
from fontTools.pens.boundsPen import BoundsPen
bp = BoundsPen(gs)
for info in buf.glyph_infos:
    gs[order[info.codepoint]].draw(bp)
ymin_f, ymax_f = bp.bounds[1], bp.bounds[3]
top = min(iy, baseline - ymax_f * s)
bot = max(iy + isz, baseline - ymin_f * s)
pad = 1.0
vb = (0 - pad, top - pad, width + 2 * pad, (bot - top) + 2 * pad)

def fmt(v):
    return ('%.2f' % v).rstrip('0').rstrip('.')

icon_g = f'<g transform="translate(0 {fmt(iy)}) scale({k:.6f})" fill="#0DC09D">' + ''.join(f'<path d="{d}"/>' for d in icon_paths) + '</g>'
vbs = ' '.join(fmt(v) for v in vb)

def svg(text_fill_attr, style=''):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vbs}" class="nfdl" role="img" aria-label="nf-diff">'
            f'{style}{icon_g}<path class="nfdl-t" {text_fill_attr} d="{text_d}"/></svg>\n')

open(OUT + '/inline.svg', 'w').write(svg('fill="currentColor"'))
open(OUT + '/standalone.svg', 'w').write(svg('', '<style>.nfdl-t{fill:#0d1117}@media (prefers-color-scheme:dark){.nfdl-t{fill:#fff}}</style>'))
print('viewBox', vbs, 'asc', asc, 'desc', desc, 'baseline', baseline, 'width', width)
