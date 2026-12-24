"""Compile and rasterize the actual app AGSL via Skia RuntimeEffect (host).
This verifies shader math/pixels, not Android composition or phone performance.
The synthetic scene is intentionally high-contrast so real sampling is measurable.
"""
from pathlib import Path
import argparse
import json
import re
import subprocess
import numpy as np
import skia

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/kotlin/com/mochyy/mochymusic/ui/component/QoreOpticalLens.kt"
W, H, M = 420, 100, 8

def make_scene():
    surface = skia.Surface(W, H)
    canvas = surface.getCanvas()
    canvas.clear(skia.Color(9, 26, 42))
    for x in range(0, W, 24):
        color = [(11, 85, 128), (10, 40, 58), (36, 126, 101), (24, 52, 118)][(x // 24) % 4]
        canvas.drawRect(skia.Rect.MakeXYWH(x, 0, 12, H), skia.Paint(Color=skia.Color(*color)))
    for y in range(0, H, 17):
        canvas.drawLine(0, y, W, y + 10, skia.Paint(Color=skia.Color(171, 193, 211), StrokeWidth=2))
    return surface.makeImageSnapshot()

def render(effect, scene, *, depth=24., pill=2., kind=0., tint=.23, corner=42., original=False):
    builder = skia.RuntimeEffectBuilder(effect)
    builder.setChild("content", scene.makeShader(skia.TileMode.kClamp, skia.TileMode.kClamp))
    uniforms = dict(size=[float(W),float(H)], margin=float(M), radius=corner, density=1.,
        quality=1., kind=kind, chrome=[.075,.075,.075,1.], accent=[.7,1.,.2,1.],
        bevel=18., depth=depth, falloff=2., dispersion=0., saturation=1., veil=.35,
        highlight=1., rimFloor=.13, rimWidth=1.25, rimVivid=.68, rimCorners=0.,
        rimReach=0., rimThick=.6, glow=.03, glowWidth=14., glowShape=0.,
        lightMode=0., tintAlpha=tint, dimming=0., miniCorner=20., navCorner=0.,
        pill=[321.,19.,398.,81.] if kind==0. else [0.,0.,0.,0.],
        pillShown=1. if kind==0. else 0., pillLift=0., pillGlass=pill, pillOwn=0., frosted=0.)
    if original:
        uniforms.update(highlight=.8, rimFloor=.11, rimWidth=1.1, rimVivid=.58)
    for key, value in uniforms.items():
        try:
            builder.setUniform(key, value)
        except RuntimeError:
            # Skia optimizes unused uniforms (e.g. accent); do not ignore a
            # declaration actually used by the shader.
            if key not in ("accent",):
                raise
    surface = skia.Surface(W,H)
    surface.getCanvas().clear(skia.ColorTRANSPARENT)
    surface.getCanvas().drawRect(skia.Rect.MakeWH(W,H), skia.Paint(Shader=builder.makeShader()))
    return surface.makeImageSnapshot()

def pixels(image):
    return np.asarray(image.toarray()).astype(np.int16)

def mean_delta(a,b,mask):
    return float(np.abs(a[:,:,:3]-b[:,:,:3])[mask].mean())

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--output",type=Path,required=True)
    parser.add_argument("--source",type=Path,default=SOURCE)
    parser.add_argument("--baseline-commit",default="3356bd5af222045f997f4345145db816dbefd3b2")
    args=parser.parse_args()
    src=args.source.read_text(encoding="utf-8")
    shader=re.search(r'QoreBackdropGlassSource = """(.*?)"""',src,re.S).group(1)
    effect=skia.RuntimeEffect.MakeForShader(shader)
    scene=make_scene()
    active=render(effect,scene)
    flat=render(effect,scene,depth=0.,pill=0.)
    no_pill=render(effect,scene,pill=0.)
    card=render(effect,scene,kind=3.,tint=.48,corner=18.)
    card_flat=render(effect,scene,kind=3.,tint=.48,corner=18.,depth=0.)
    a,f,n,c,cf=map(pixels,(active,flat,no_pill,card,card_flat))
    yy,xx=np.mgrid[:H,:W]
    outer=(yy>=M+2)&(yy<=M+15)&(xx>=80)&(xx<=280)
    capsule=(xx>=320)&(xx<=397)&(yy>=19)&(yy<=81)
    card_edge=(yy>=M+2)&(yy<=M+15)&(xx>=50)&(xx<=370)
    center=(yy>=42)&(yy<=58)&(xx>=100)&(xx<=275)
    # Render the actual signed previous shader with its old stored-Off capsule
    # and old default depth/tint, not a mocked or hand-painted predecessor.
    baseline_src=subprocess.check_output(["git","show",f"{args.baseline_commit}:{SOURCE.relative_to(ROOT)}"],cwd=ROOT,text=True)
    baseline_shader=re.search(r'QoreBackdropGlassSource = """(.*?)"""',baseline_src,re.S).group(1)
    baseline=render(skia.RuntimeEffect.MakeForShader(baseline_shader),scene,
                    depth=20.,pill=0.,tint=.30,original=True)
    old=pixels(baseline)
    stats=dict(previous_capsule_delta=mean_delta(a,old,capsule),
       previous_rim_delta=mean_delta(a,old,outer),rim_delta=mean_delta(a,f,outer),pill_delta=mean_delta(a,n,capsule),
       card_edge_delta=mean_delta(c,cf,card_edge),center_delta=mean_delta(a,f,center),
       alpha_corner=int(a[0,0,3]),alpha_center=int(a[50,180,3]))
    print(json.dumps(stats,indent=2))
    assert stats["previous_capsule_delta"]>6 and stats["previous_rim_delta"]>3, "No visible difference from previous behavior"
    assert stats["rim_delta"]>7, "Nav edge does not meaningfully refract"
    assert stats["pill_delta"]>5, "Selected tab flattens instead of refracting"
    assert stats["card_edge_delta"]>5, "Card does not refract"
    assert stats["center_delta"]<2, "Lens must not distort the central content"
    assert stats["alpha_corner"]<5 and stats["alpha_center"]>245, "Rounded mask invalid"
    args.output.mkdir(parents=True,exist_ok=True)
    for name,image in [("fixture",scene),("previous-optical-stored-off",baseline),("nav-optical",active),("nav-flat-control",flat),
                       ("nav-pill-off-control",no_pill),("card-optical",card),("card-flat-control",card_flat)]:
        image.save(str(args.output/(name+".png")),skia.kPNG)
    comparison=skia.Surface(W,H*2+16)
    comparison.getCanvas().clear(skia.Color(24,31,40))
    comparison.getCanvas().drawImage(baseline,0,0)
    comparison.getCanvas().drawImage(active,0,H+16)
    comparison.makeImageSnapshot().save(str(args.output/"previous-vs-recovery.png"),skia.kPNG)
    (args.output/"optics-report.json").write_text(json.dumps(stats,indent=2)+"\n")
    print("Verified rasterized AGSL: actual backdrop bend, selected capsule and card lens")

if __name__=="__main__":
    main()
