#!/usr/bin/env python3
"""Previa de conferencia: compoe pacote.json + tiras originais em JPGs. Referencia do render para o app Kotlin.

Uso: python previa.py pacote.json PASTA_ORIGINAIS PASTA_SAIDA

Render de cada regiao (por pagina): 1) cola o patch (WebP limpo) em (x,y); 2) layout.ajustar(pt, caixa_texto.w/h, fonte_px);
3) desenha cada linha centralizada em caixa.x + cx, baseline = caixa.y + cy + ALTURA_CAIXA_ALTA*tam/2, cor com contorno.
Regioes partidas entre paginas aparecem nas duas (mesmo id, mesma caixa em coordenadas da pagina): o recorte da pagina corta o texto.
"""
import base64
import io
import json
import os
import sys

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import layout  # noqa: E402


def contorno_px(tam):
    return max(1, round(tam / 14))


def desenhar_regiao(img, draw, reg, medir, fontes):
    if reg.get("patch"):
        p = Image.open(io.BytesIO(base64.b64decode(reg["patch"]))).convert("RGB")
        img.paste(p, (reg["x"], reg["y"]))
    cx = reg["caixa_texto"]
    r = layout.ajustar(reg["pt"], cx["w"], cx["h"], reg["fonte_px"], medir)
    tam = r["tam"]
    if tam not in fontes:
        fontes[tam] = ImageFont.truetype(layout.FONTE, tam)
    for l in r["linhas"]:
        draw.text((cx["x"] + l["cx"], cx["y"] + l["cy"] + layout.ALTURA_CAIXA_ALTA * tam / 2), l["texto"], font=fontes[tam],
                  fill=reg["cor"], anchor="ms", stroke_width=contorno_px(tam), stroke_fill=reg["contorno"])
    return r


def compor(pacote, pasta_orig, pasta_saida, so=None):
    os.makedirs(pasta_saida, exist_ok=True)
    medir = layout.medidor_pil()
    fontes = {}
    resumo = {"regioes": 0, "palavras_cortadas": 0}
    for pg in pacote["paginas"]:
        if so is not None and pg["indice"] not in so:
            continue
        img = Image.open(os.path.join(pasta_orig, pg["arquivo"])).convert("RGB")
        draw = ImageDraw.Draw(img)
        for reg in pg["regioes"]:
            r = desenhar_regiao(img, draw, reg, medir, fontes)
            resumo["regioes"] += 1
            # conferencia: toda palavra do pt aparece inteira numa linha e cada linha cabe na largura da caixa
            pal = [p for l in r["linhas"] for p in l["texto"].split(" ") if p]
            if pal != [p for p in layout.preparar_texto(reg["pt"]).split(" ") if p]:
                resumo["palavras_cortadas"] += 1
            for l in r["linhas"]:
                if medir(l["texto"], r["tam"]) > reg["caixa_texto"]["w"] + 1:
                    resumo["palavras_cortadas"] += 1
        img.save(os.path.join(pasta_saida, "%03d.jpg" % pg["indice"]), quality=88)
    return resumo


if __name__ == "__main__":
    pac = json.load(open(sys.argv[1], encoding="utf-8"))
    print(compor(pac, sys.argv[2], sys.argv[3]))
