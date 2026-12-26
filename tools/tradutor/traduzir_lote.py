#!/usr/bin/env python3
"""Tradutor EN->PT-BR de manhwa em lote (Colab). Gera pacote.json por capitulo; a imagem original nunca e alterada.

Fases: (1) corte em faixas lisas, (2) deteccao/OCR/inpaint com manga-image-translator (so GPU, sem IA),
(3) UMA chamada Gemini para todos os capitulos do lote, (4) pacote por capitulo.
Uso: ver README.md. A chave do Gemini vem SO de os.environ['GEMINI_API_KEY'] (nunca impressa nem gravada).
"""
import argparse
import asyncio
import base64
import glob
import hashlib
import io
import json
import os
import re
import shutil
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import numpy as np
from PIL import Image

AQUI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, AQUI)
import layout  # noqa: E402

EXT = (".jpg", ".jpeg", ".png", ".webp")
MODELOS = ["gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.6-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"]
ALVO_BLOCO = 2800          # altura alvo de cada bloco (px)
JANELA_CORTE = 700         # procura corte uniforme +-janela em volta do alvo
STD_UNIFORME = 4.0         # desvio padrao maximo de uma linha para ser "lisa"
FATOR_FONTE = 1.4         # fonte_px (Gochi) = font_size_detectado * FATOR (calibrado na previa)
EXP_CAIXA_X, EXP_CAIXA_Y = 0.10, 0.08   # expansao da caixa de texto sobre o texto original (cada lado)
WEBP_Q = 80
THREADS_DOWNLOAD = 8
PROB_MIN_OCR = 0.3          # abaixo disso o OCR e ruido (ex.: "......" lido como "ee"): fica original
PROMPT_VERSAO = "2"        # sobe quando prompt/regras mudam: entra no hash e invalida cache/tm.json
FATOR_GAP_BALAO = 0.6      # junta linhas do mesmo balao se o vao vertical < 0,6 x altura de linha (font_size)
ONOMATOPEIAS = {"BANG", "BOOM", "THUD", "CRASH", "SLAM", "SPLASH", "THUMP", "CLICK", "KNOCK", "SWISH", "WHOOSH"}


# ----------------------------------------------------------------------------- utilidades puras
def norm(t):
    return re.sub(r"\s+", " ", (t or "").strip()).upper()


def hash_texto(obra, en, versao=PROMPT_VERSAO):
    return hashlib.sha1((versao + "\0" + obra + "\0" + norm(en)).encode("utf-8")).hexdigest()[:16]


def deve_traduzir(en, prob=None):
    """Pula pontuacao pura, letra solta, OCR de baixa confianca (prob), ruido ("ee" de "......") e onomatopeia/grito
    (AAAH, HMM, HA HA, BANG). O que pula fica ORIGINAL (sem patch, sem texto)."""
    letras = [c.lower() for c in en if c.isalpha()]
    if len(letras) < 2:
        return False
    if prob is not None and prob < PROB_MIN_OCR:
        return False
    if len(set(letras)) == 1:   # "ee", "AA": pontos/ruido lidos como a mesma letra
        return False
    if len(letras) < 0.3 * len(re.sub(r"\s", "", en)):   # mais simbolo que letra
        return False
    if len(letras) >= 3 and len(set(letras)) <= 2:
        return False
    if norm(re.sub(r"[^\w\s]", "", en)) in ONOMATOPEIAS:
        return False
    return True


def juntar_regioes(regs, fator=FATOR_GAP_BALAO):
    """Junta regioes do mesmo balao (o detector as parte em linhas): caixas com sobreposicao horizontal (>=25% da mais estreita)
    e vao vertical < fator x altura de linha (maior font_size do par). Uniao das caixas, texto na ordem de leitura (y, x)."""
    n = len(regs)
    pai = list(range(n))

    def raiz(i):
        while pai[i] != i:
            pai[i] = pai[pai[i]]
            i = pai[i]
        return i

    for i in range(n):
        for j in range(i + 1, n):
            a, b = regs[i], regs[j]
            sobre = min(a["x1"], b["x1"]) - max(a["x0"], b["x0"])
            vao = max(a["y0"], b["y0"]) - min(a["y1"], b["y1"])
            linha = max(a["font_size"], b["font_size"])
            if sobre >= 0.25 * min(a["x1"] - a["x0"], b["x1"] - b["x0"]) and sobre > 0 and vao < fator * linha:
                pai[raiz(i)] = raiz(j)
    grupos = {}
    for i in range(n):
        grupos.setdefault(raiz(i), []).append(i)
    saida = []
    for idx in grupos.values():
        membros = sorted((regs[i] for i in idx), key=lambda r: (r["y0"], r["x0"]))
        if len(membros) == 1:
            saida.append(membros[0])
            continue
        base = dict(max(membros, key=lambda r: (r["x1"] - r["x0"]) * (r["y1"] - r["y0"])))   # cor/fonte/angulo do maior
        base.update({"en": " ".join(r["en"].strip() for r in membros), "x0": min(r["x0"] for r in membros),
                     "y0": min(r["y0"] for r in membros), "x1": max(r["x1"] for r in membros), "y1": max(r["y1"] for r in membros)})
        saida.append(base)
    return sorted(saida, key=lambda r: (r["y0"], r["x0"]))


def achar_cortes(linha_lisa, alvo=ALVO_BLOCO, janela=JANELA_CORTE):
    """Indices de linha onde cortar (o corte fica no meio da faixa lisa mais longa perto do alvo).
    linha_lisa: bool[altura]. Sem faixa lisa na janela: corte seco no alvo."""
    n = len(linha_lisa)
    cortes, pos = [], 0
    while n - pos > alvo + janela:
        ideal = pos + alvo
        ini, fim = max(pos + 200, ideal - janela), min(n - 1, ideal + janela)
        melhor, melhor_pont = None, -1
        i = ini
        while i <= fim:
            if linha_lisa[i]:
                j = i
                while j + 1 <= fim and linha_lisa[j + 1]:
                    j += 1
                pont = (j - i + 1) * 10000 - abs((i + j) // 2 - ideal)  # faixa longa primeiro, perto do alvo
                if pont > melhor_pont:
                    melhor, melhor_pont = (i + j) // 2, pont
                i = j + 1
            else:
                i += 1
        corte = melhor if melhor is not None else ideal
        cortes.append(corte)
        pos = corte
    return cortes


def listar_tiras(pasta):
    return sorted(f for f in glob.glob(os.path.join(pasta, "*")) if f.lower().endswith(EXT))


def _get(u):
    for t in range(3):
        try:
            return urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}), timeout=60).read()
        except (urllib.error.URLError, TimeoutError):
            if t == 2:
                raise
            time.sleep(2 * (t + 1))


def baixar_urls(urls, destino):
    """Baixa a lista de imagens em paralelo (THREADS_DOWNLOAD); os nomes NNN.ext seguem a ordem da lista."""
    from concurrent.futures import ThreadPoolExecutor
    os.makedirs(destino, exist_ok=True)

    def uma(iu):
        i, u = iu
        ext = os.path.splitext(u.split("?")[0])[1] or ".jpg"
        open(os.path.join(destino, "%03d%s" % (i, ext)), "wb").write(_get(u))

    with ThreadPoolExecutor(THREADS_DOWNLOAD) as ex:   # map propaga a 1a excecao
        list(ex.map(uma, enumerate(urls)))
    return destino


def baixar(url, destino):
    """URL de .zip/.cbz, de .json (lista de URLs de imagem) ou de imagem unica. Na VM, nao localmente."""
    os.makedirs(destino, exist_ok=True)
    dados = _get(url)
    low = url.lower().split("?")[0]
    if low.endswith((".zip", ".cbz")):
        import zipfile
        zipfile.ZipFile(io.BytesIO(dados)).extractall(destino)
        for raiz, _, arqs in os.walk(destino):  # achata subpastas
            for a in arqs:
                if raiz != destino and a.lower().endswith(EXT):
                    os.replace(os.path.join(raiz, a), os.path.join(destino, a))
    elif low.endswith(".json"):
        baixar_urls(json.loads(dados), destino)
    else:
        open(os.path.join(destino, "000" + (os.path.splitext(low)[1] or ".jpg")), "wb").write(dados)
    return destino


# ----------------------------------------------------------------------------- fase 1: blocos
def linhas_lisas(arr, pedaco=256):
    """bool[altura]: linha lisa = desvio padrao horizontal (max dos canais) < STD_UNIFORME. Em pedacos de linhas
    e float32 (o std em float64 da imagem inteira estoura a RAM em capitulos longos)."""
    n = arr.shape[0]
    saida = np.empty(n, dtype=bool)
    for a in range(0, n, pedaco):
        fat = arr[a:a + pedaco].astype(np.float32)
        saida[a:a + pedaco] = fat.std(axis=1).max(axis=1) < STD_UNIFORME
    return saida


def agrupar_por_largura(larguras):
    """Indices [ini, fim) de grupos de tiras CONSECUTIVAS de mesma largura."""
    grupos, ini = [], 0
    for i in range(1, len(larguras) + 1):
        if i == len(larguras) or larguras[i] != larguras[ini]:
            grupos.append((ini, i))
            ini = i
    return grupos


def montar_blocos(tiras):
    """Agrupa tiras consecutivas de mesma largura (sem padding) e corta cada grupo em blocos lisos.
    Retorna (blocos RGB, offsets y globais de cada bloco, offsets y das tiras, larguras reais das tiras)."""
    imgs = [np.array(Image.open(t).convert("RGB")) for t in tiras]
    larguras = [i.shape[1] for i in imgs]
    offs_tira = [0]
    for i in imgs:
        offs_tira.append(offs_tira[-1] + i.shape[0])
    blocos, offs_bloco = [], []
    for ini, fim in agrupar_por_largura(larguras):
        tudo = np.concatenate(imgs[ini:fim], axis=0)
        bordas = [0] + achar_cortes(linhas_lisas(tudo)) + [tudo.shape[0]]
        for k in range(len(bordas) - 1):
            blocos.append(tudo[bordas[k]:bordas[k + 1]])
            offs_bloco.append(offs_tira[ini] + bordas[k])
        del tudo
    return blocos, offs_bloco, offs_tira, larguras


# ----------------------------------------------------------------------------- fase 2: MIT (so na VM com GPU)
MARGEM_RECORTE = 96        # contexto em volta de cada regiao de texto para o LaMa (px)
MODO_INPAINT = os.environ.get("INPAINT_MODO", "recorte")   # "recorte" (padrao) ou "bloco" (modo antigo: bloco inteiro)


def agrupar_recortes(caixas, shape, margem=MARGEM_RECORTE, mult=8):
    """caixas: [(x0,y0,x1,y1)] da mascara; shape=(h,w). Expande cada uma por `margem`, funde as que se tocam e alinha
    o tamanho a multiplo de `mult` (o LaMa reamostra imagens fora do multiplo de 8). Retorna [(x0,y0,x1,y1)] dentro da imagem."""
    h, w = shape[:2]
    bs = [[max(0, x0 - margem), max(0, y0 - margem), min(w, x1 + margem), min(h, y1 + margem)] for x0, y0, x1, y1 in caixas]
    mudou = True
    while mudou:
        mudou = False
        for i in range(len(bs)):
            for j in range(i + 1, len(bs)):
                a, b = bs[i], bs[j]
                if a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]:
                    bs[i] = [min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3])]
                    del bs[j]
                    mudou = True
                    break
            if mudou:
                break
    saida = []
    for x0, y0, x1, y1 in bs:
        x1 = min(w, x0 + -(-(x1 - x0) // mult) * mult)
        x0 = max(0, x1 - -(-(x1 - x0) // mult) * mult)
        y1 = min(h, y0 + -(-(y1 - y0) // mult) * mult)
        y0 = max(0, y1 - -(-(y1 - y0) // mult) * mult)
        saida.append((x0, y0, x1, y1))
    return sorted(saida, key=lambda c: (c[1], c[0]))


async def _inpaint_oom(d_inp, cfg, img, mask, device):
    """LaMa no tamanho da config (1536); reduz 1024->768->512 SO se faltar memoria da GPU (ultimo recurso)."""
    import torch
    for sz in (cfg.inpainter.inpainting_size, 1024, 768, 512):
        try:
            return await d_inp(cfg.inpainter.inpainter, img, mask, cfg.inpainter, sz, device, False)
        except torch.OutOfMemoryError:
            print("[mit] OOM inpaint em %d, reduzindo" % sz, flush=True)
            torch.cuda.empty_cache()
    raise RuntimeError("OOM inpaint em todos os tamanhos")


async def _inpaint_recortes(d_inp, cfg, img, mask, device):
    """Inpaint so em recortes ao redor do texto (mesma inpainting_size); cola de volta. Fora da mascara nada muda."""
    import cv2
    n, _, st, _ = cv2.connectedComponentsWithStats((mask > 127).astype(np.uint8), connectivity=8)
    caixas = [(int(x), int(y), int(x + w), int(y + h)) for x, y, w, h, _a in st[1:]]
    if not caixas:
        return img
    out = np.array(img, dtype=np.uint8, copy=True)
    for x0, y0, x1, y1 in agrupar_recortes(caixas, img.shape):
        r = await _inpaint_oom(d_inp, cfg, np.ascontiguousarray(img[y0:y1, x0:x1]), np.ascontiguousarray(mask[y0:y1, x0:x1]), device)
        out[y0:y1, x0:x1] = np.asarray(r, dtype=np.uint8)
    return out


async def _mit_bloco(tradutor, cfg, arr):
    from manga_translator import Context
    from manga_translator.utils import load_image
    from manga_translator.mask_refinement import dispatch as d_mask
    from manga_translator.inpainting import dispatch as d_inp
    from manga_translator.detection import dispatch as d_det
    from manga_translator.ocr import dispatch as d_ocr
    from manga_translator.textline_merge import dispatch as d_merge

    ctx = Context()
    ctx.input = Image.fromarray(arr)
    ctx.img_rgb, _ = load_image(ctx.input)
    dt = cfg.detector
    ctx.textlines, ctx.mask_raw, ctx.mask = await d_det(
        dt.detector, ctx.img_rgb, dt.detection_size, dt.text_threshold, dt.box_threshold, dt.unclip_ratio,
        dt.det_invert, dt.det_gamma_correct, dt.det_rotate, dt.det_auto_rotate, tradutor.device, False)
    if not ctx.textlines:
        return arr, []
    tl = await d_ocr(cfg.ocr.ocr, ctx.img_rgb, ctx.textlines, cfg.ocr, tradutor.device, False)
    tl = [t for t in tl if t.text.strip()]
    if not tl:
        return arr, []
    regs = await d_merge(tl, ctx.img_rgb.shape[1], ctx.img_rgb.shape[0], verbose=False)
    regs = [r for r in regs if deve_traduzir(r.text, getattr(r, "prob", None))]   # so limpa o que vai ser traduzido
    if not regs:
        return arr, []
    mask = await d_mask(regs, ctx.img_rgb, ctx.mask_raw, "fit_text", cfg.mask_dilation_offset, cfg.ocr.ignore_bubble, False, tradutor.kernel_size)
    if MODO_INPAINT == "bloco":
        limpo = await _inpaint_oom(d_inp, cfg, ctx.img_rgb, mask, tradutor.device)
    else:
        limpo = await _inpaint_recortes(d_inp, cfg, ctx.img_rgb, mask, tradutor.device)
    out = []
    for r in regs:
        fg, bg = r.get_font_colors()
        x0, y0, x1, y1 = [int(v) for v in r.xyxy]
        out.append({"en": r.text.strip(), "x0": x0, "y0": y0, "x1": x1, "y1": y1, "font_size": int(r.font_size),
                    "fg": [int(v) for v in fg], "bg": [int(v) for v in bg], "angulo": float(r.angle)})
    return np.asarray(limpo, dtype=np.uint8), out


def fase_mit(blocos, pasta_cap, cfg_json):
    """Roda deteccao+OCR+inpaint em cada bloco; guarda limpo/bNNN.png e regioes.json (retomavel)."""
    os.makedirs(os.path.join(pasta_cap, "limpo"), exist_ok=True)
    arq_reg = os.path.join(pasta_cap, "regioes.json")
    regioes = json.load(open(arq_reg, encoding="utf-8")) if os.path.exists(arq_reg) else {}
    if len(regioes) == len(blocos):
        return regioes
    os.environ.setdefault("PYTORCH_CUDA_ALLOC_CONF", "expandable_segments:True")
    sys.path.insert(0, "/content/mit")
    from manga_translator import MangaTranslator
    from manga_translator.config import Config
    cfg = Config(**cfg_json)
    mt = MangaTranslator({"use_gpu": True, "kernel_size": cfg_json.get("kernel_size", 3), "verbose": False, "models_ttl": 0})
    loop = asyncio.new_event_loop()
    for i, arr in enumerate(blocos):
        chave = "b%03d" % i
        if chave in regioes:
            continue
        t0 = time.time()
        limpo, regs = loop.run_until_complete(_mit_bloco(mt, cfg, arr))
        Image.fromarray(limpo).save(os.path.join(pasta_cap, "limpo", chave + ".png"))
        regioes[chave] = regs
        json.dump(regioes, open(arq_reg, "w", encoding="utf-8"), ensure_ascii=False)
        print("[mit] %s %d/%d %d regioes %.1fs" % (os.path.basename(pasta_cap), i + 1, len(blocos), len(regs), time.time() - t0), flush=True)
    return regioes


# ----------------------------------------------------------------------------- fase 3: Gemini
SCHEMA = {
    "type": "OBJECT",
    "properties": {
        "traducoes": {"type": "ARRAY", "items": {"type": "OBJECT", "properties": {"id": {"type": "INTEGER"}, "pt": {"type": "STRING"}}, "required": ["id", "pt"]}},
        "glossario_novo": {"type": "ARRAY", "items": {"type": "OBJECT", "properties": {"en": {"type": "STRING"}, "pt": {"type": "STRING"}}, "required": ["en", "pt"]}},
    },
    "required": ["traducoes", "glossario_novo"],
}


def _registrar(uso, rec):
    rec["ts"] = int(time.time())
    with open(uso, "a", encoding="utf-8") as f:
        f.write(json.dumps(rec, ensure_ascii=False) + "\n")


def chamar_gemini(prompt, modelos, uso, tentativas=3, espera=20):
    """Cadeia de modelos Flash gratis; espera em 429/503. Retorna (json, modelo). Chave so de os.environ."""
    chave = os.environ.get("GEMINI_API_KEY")
    if not chave:
        raise SystemExit("GEMINI_API_KEY ausente no ambiente")
    corpo_base = {
        "contents": [{"role": "user", "parts": [{"text": prompt}]}],
        "generationConfig": {"temperature": 0.3, "responseMimeType": "application/json", "responseSchema": SCHEMA,
                             "thinkingConfig": {"thinkingBudget": 0}},
    }
    for modelo in modelos:
        corpo = json.loads(json.dumps(corpo_base))
        for t in range(tentativas):
            url = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent" % modelo
            req = urllib.request.Request(url, json.dumps(corpo).encode("utf-8"),
                                         {"Content-Type": "application/json", "x-goog-api-key": chave})
            t0 = time.time()
            try:
                r = json.loads(urllib.request.urlopen(req, timeout=600).read())
                u = r.get("usageMetadata", {})
                _registrar(uso, {"ok": 1, "modelo": modelo, "in": u.get("promptTokenCount"), "out": u.get("candidatesTokenCount"),
                                 "think": u.get("thoughtsTokenCount", 0), "total": u.get("totalTokenCount"), "seg": round(time.time() - t0, 1)})
                texto = r["candidates"][0]["content"]["parts"][0]["text"]
                return json.loads(texto), modelo
            except urllib.error.HTTPError as e:
                detalhe = e.read().decode("utf-8", "replace")[:200]
                _registrar(uso, {"ok": 0, "modelo": modelo, "status": e.code, "seg": round(time.time() - t0, 1)})
                print("[gemini] %s HTTP %s %s" % (modelo, e.code, detalhe.replace(chave, "***")), flush=True)
                if e.code == 400 and "thinking" in detalhe.lower() and "thinkingConfig" in corpo["generationConfig"]:
                    del corpo["generationConfig"]["thinkingConfig"]
                    continue
                if e.code in (429, 503, 500, 504):
                    if e.code == 429 and t >= 1:
                        break  # cota do modelo esgotada: proximo modelo
                    time.sleep(espera * (t + 1))
                    continue
                break
            except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, KeyError, IndexError) as e:
                _registrar(uso, {"ok": 0, "modelo": modelo, "erro": type(e).__name__, "seg": round(time.time() - t0, 1)})
                time.sleep(espera)
    raise SystemExit("Gemini: todos os modelos da cadeia falharam")


def validar_resposta(resp, esperados):
    """Valida o schema da resposta do Gemini. Retorna ({id: pt} so dos ids esperados com texto, ids que faltaram).
    Ignora itens malformados, ids fora do pedido e repetidos (vale o primeiro)."""
    esperados = set(esperados)
    ok = {}
    itens = resp.get("traducoes") if isinstance(resp, dict) else None
    for t in itens if isinstance(itens, list) else []:
        if not isinstance(t, dict):
            continue
        i, pt = t.get("id"), t.get("pt")
        if isinstance(i, str) and i.strip().isdigit():
            i = int(i)
        if isinstance(i, int) and not isinstance(i, bool) and i in esperados and i not in ok and isinstance(pt, str) and pt.strip():
            ok[i] = pt.strip()
    return ok, esperados - set(ok)


def carregar_glossario(obra, caminho, remoto=None):
    """Glossario local; sem arquivo, o do Worker (`remoto()` -> dict, p/ nao sobrescrever o que o app ja tem); senao vazio (obra nova)."""
    if os.path.exists(caminho):
        return json.load(open(caminho, encoding="utf-8"))
    g = None
    if remoto:
        try:
            g = remoto()
        except Exception as e:  # rede/chave: segue com glossario vazio
            print("[glossario] remoto indisponivel (%s)" % type(e).__name__, flush=True)
    g = g if isinstance(g, dict) else {}
    g.setdefault("obra", obra)
    if not isinstance(g.get("termos"), dict):
        g["termos"] = {}
    return g


def mesclar_glossario(glos, novos):
    """Soma as entradas novas devolvidas pelo Gemini sem sobrescrever termos existentes. Retorna quantas entraram."""
    termos = glos.setdefault("termos", {})
    n = 0
    for g in novos:
        if isinstance(g, dict) and (g.get("en") or "").strip() and (g.get("pt") or "").strip() and g["en"].strip() not in termos:
            termos[g["en"].strip()] = g["pt"].strip()
            n += 1
    return n


def montar_prompt(obra, glos, regras, falas_por_cap):
    ids = [i for falas in falas_por_cap.values() for i, _ in falas]
    entrada = {"obra": obra, "glossario": glos.get("termos", {}),
               "capitulos": [{"capitulo": c, "falas": [{"id": i, "en": en} for i, en in falas]} for c, falas in falas_por_cap.items()]}
    return ("Voce traduz falas de manhwa (ingles -> portugues do Brasil).\n\n## Regras de estilo\n" + regras +
            "\n\n## Tarefa\nTraduza TODAS as falas da entrada. Devolva JSON com `traducoes` (um item por id, mesmo id, sem unir nem dividir) "
            "e `glossario_novo` (nomes proprios/termos recorrentes novos que nao estao no glossario, com a forma a manter em PT; "
            "lista vazia se nao houver). As falas estao em ordem de leitura: use o contexto das anteriores.\n"
            "Sao exatamente %d falas, com os ids %s: `traducoes` deve ter %d itens, um para CADA um desses ids, nenhum pulado "
            "(se a fala for so um som ou nome, devolva-a como esta).\n\n## Entrada\n" % (len(ids), json.dumps(ids), len(ids)) +
            json.dumps(entrada, ensure_ascii=False))


def fase_gemini(obra, regs_por_cap, args):
    """regs_por_cap: {cap: [regiao dict com 'en','hash']} -> preenche 'pt'. Uma chamada para todo o lote."""
    tm_path = os.path.join(args.cache, "tm.json")
    tm = json.load(open(tm_path, encoding="utf-8")) if os.path.exists(tm_path) else {}
    glos_path = os.path.join(args.glossarios, obra + ".json")
    remoto = (lambda: _api("GET", "/api/traducao/glossario/" + urllib.parse.quote(obra, safe=""))) if os.environ.get("TRADUTOR_KEY") else None
    glos = carregar_glossario(obra, glos_path, remoto)
    regras = open(os.path.join(AQUI, "regras_estilo.md"), encoding="utf-8").read()
    uso = os.path.join(args.trabalho, "uso.jsonl")

    pendentes = {}  # hash -> en (unico)
    for regs in regs_por_cap.values():
        for r in regs:
            if r["hash"] in tm:
                r["pt"] = tm[r["hash"]]
            elif r["hash"] not in pendentes:
                pendentes[r["hash"]] = r["en"]
    total = sum(len(v) for v in regs_por_cap.values())
    print("[gemini] %d falas, %d a traduzir (%d textos unicos), resto na memoria" % (
        total, sum(1 for v in regs_por_cap.values() for r in v if "pt" not in r), len(pendentes)), flush=True)
    chamadas, novos = 0, []
    ids = {i: h for i, h in enumerate(pendentes)}
    faltam = set(ids)
    while faltam and chamadas < 2:
        por_cap, vistos = {}, set()
        # ordem de leitura: percorre capitulos/regioes e envia cada hash pendente uma vez
        h2id = {h: i for i, h in ids.items()}
        for cap, regs in regs_por_cap.items():
            for r in regs:
                i = h2id.get(r["hash"])
                if i is not None and i in faltam and i not in vistos:
                    vistos.add(i)
                    por_cap.setdefault(cap, []).append((i, r["en"]))
        resp, modelo = chamar_gemini(montar_prompt(obra, glos, regras, por_cap), args.modelos, uso)
        chamadas += 1
        ok, _ = validar_resposta(resp, faltam)
        for i, pt in ok.items():
            tm[ids[i]] = pt
            faltam.discard(i)
        novos += resp.get("glossario_novo", []) if isinstance(resp.get("glossario_novo"), list) else []
        print("[gemini] chamada %d (%s): faltam %d" % (chamadas, modelo, len(faltam)), flush=True)
    for regs in regs_por_cap.values():
        for r in regs:
            r["pt"] = tm.get(r["hash"]) or r["en"]   # sem traducao: mantem o ingles (nunca fica vazio)
    os.makedirs(args.cache, exist_ok=True)
    json.dump(tm, open(tm_path, "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    mesclar_glossario(glos, novos)   # obra nova: o arquivo nasce aqui e o --enviar o publica
    os.makedirs(args.glossarios, exist_ok=True)
    json.dump(glos, open(glos_path, "w", encoding="utf-8"), ensure_ascii=False, indent=1, sort_keys=True)
    return chamadas


# ----------------------------------------------------------------------------- fase 4: pacote
def hex_cor(rgb):
    return "#%02x%02x%02x" % tuple(max(0, min(255, int(v))) for v in rgb)


def _b64_webp(arr):
    buf = io.BytesIO()
    Image.fromarray(arr).save(buf, "WEBP", quality=WEBP_Q, method=6)
    return base64.b64encode(buf.getvalue()).decode("ascii")


def montar_pacote(obra, cap, tiras, blocos, offs_bloco, offs_tira, larguras, regioes, pasta_cap):
    paginas = []
    for i, t in enumerate(tiras):
        paginas.append({"indice": i, "arquivo": os.path.basename(t), "w": larguras[i], "h": offs_tira[i + 1] - offs_tira[i], "regioes": []})
    n_reg = 0
    for bi, bloco in enumerate(blocos):
        chave = "b%03d" % bi
        limpo = np.array(Image.open(os.path.join(pasta_cap, "limpo", chave + ".png")).convert("RGB"))
        for r in regioes.get(chave, []):
            # patch = bbox do que mudou no inpaint perto do texto (fallback: bbox do texto + folga)
            px0, py0 = max(0, r["x0"] - 30), max(0, r["y0"] - 30)
            px1, py1 = min(bloco.shape[1], r["x1"] + 30), min(bloco.shape[0], r["y1"] + 30)
            dif = np.abs(limpo[py0:py1, px0:px1].astype(np.int16) - bloco[py0:py1, px0:px1].astype(np.int16)).max(axis=2) > 12
            ys, xs = np.where(dif)
            if len(xs):
                x0, x1, y0, y1 = px0 + xs.min() - 1, px0 + xs.max() + 2, py0 + ys.min() - 1, py0 + ys.max() + 2
            else:
                x0, x1, y0, y1 = r["x0"] - 4, r["x1"] + 4, r["y0"] - 4, r["y1"] + 4
            x0, y0 = max(0, x0), max(0, y0)
            x1, y1 = min(bloco.shape[1], x1), min(bloco.shape[0], y1)
            tw, th = r["x1"] - r["x0"], r["y1"] - r["y0"]
            cx0, cy0 = r["x0"] - tw * EXP_CAIXA_X, r["y0"] - th * EXP_CAIXA_Y
            cw, ch = tw * (1 + 2 * EXP_CAIXA_X), th * (1 + 2 * EXP_CAIXA_Y)
            gy = offs_bloco[bi]  # y global do bloco
            fonte = int(round(r["font_size"] * FATOR_FONTE / 2.0) * 2)
            n_reg += 1
            for p in paginas:
                top = offs_tira[p["indice"]]
                bot = top + p["h"]
                tem_patch = (gy + y0) < bot and (gy + y1) > top
                tem_texto = (gy + cy0) < bot and (gy + cy0 + ch) > top
                if not (tem_patch or tem_texto):
                    continue
                e = {"id": n_reg, "caixa_texto": {"x": round(cx0), "y": round(gy + cy0 - top), "w": round(cw), "h": round(ch)},
                     "fonte_px": fonte, "cor": hex_cor(r["fg"]), "contorno": hex_cor(r["bg"]), "en": r["en"], "pt": r["pt"], "hash": r["hash"]}
                if tem_patch:
                    ya, yb = max(gy + y0, top), min(gy + y1, bot)
                    e.update({"x": int(x0), "y": int(ya - top), "w": int(x1 - x0), "h": int(yb - ya),
                              "patch": _b64_webp(limpo[ya - gy:yb - gy, x0:x1])})
                else:
                    e.update({"x": 0, "y": 0, "w": 0, "h": 0, "patch": None})
                p["regioes"].append(e)
    return {"versao": 1, "obra": obra, "capitulo": cap, "fonte": "Gochi Hand", "paginas": paginas}


# ----------------------------------------------------------------------------- principal
# ----------------------------------------------------------------------------- Worker (fila e envio)
# URL base: a mesma do app (juju-manga/js/config.js, WORKER_URL); JUJU_WORKER_URL sobrescreve. Chave: so de os.environ['TRADUTOR_KEY'].
WORKER_URL = os.environ.get("JUJU_WORKER_URL", "").rstrip("/")


def _api(metodo, caminho, corpo=None):
    base = os.environ.get("JUJU_WORKER_URL", WORKER_URL).rstrip("/")
    dados = json.dumps(corpo, ensure_ascii=False, separators=(",", ":")).encode("utf-8") if corpo is not None else None
    req = urllib.request.Request(base + caminho, data=dados, method=metodo,
                                 headers={"X-Tradutor-Key": os.environ["TRADUTOR_KEY"], "Content-Type": "application/json", "User-Agent": "tradutor-lote"})
    return json.loads(urllib.request.urlopen(req, timeout=120).read() or b"{}")


def filtrar_fila(itens):
    """Aceita so itens com urlsPaginas (o tradutor nao raspa fonte). Devolve (aceitos, ignorados)."""
    ok = [i for i in itens if i.get("urlsPaginas")]
    return ok, [i for i in itens if not i.get("urlsPaginas")]


def ler_fila():
    aceitos, ignorados = filtrar_fila(_api("GET", "/api/traducao/fila").get("itens", []))
    for i in ignorados:
        print("[fila] ignorado (sem urlsPaginas): %s/%s" % (i.get("fonte"), i.get("capituloId")), flush=True)
    for i in aceitos:
        print("[fila] %s/%s obra=%s paginas=%d" % (i["fonte"], i["capituloId"], i["obra"], len(i["urlsPaginas"])), flush=True)
    print("[fila] %d aceito(s), %d ignorado(s)" % (len(aceitos), len(ignorados)), flush=True)
    return aceitos


def enviar_capitulo(fonte, cap, pacote_path, obra, glos_path):
    q = urllib.parse.quote
    pacote = json.load(open(pacote_path, encoding="utf-8"))
    _api("PUT", "/api/traducao/pacote/%s/%s" % (q(fonte, safe=""), q(cap, safe="")), pacote)
    if os.path.exists(glos_path):
        _api("PUT", "/api/traducao/glossario/" + q(obra, safe=""), json.load(open(glos_path, encoding="utf-8")))
    _api("DELETE", "/api/traducao/fila", {"fonte": fonte, "capituloId": cap})
    print("[enviar] %s/%s enviado e removido da fila" % (fonte, cap), flush=True)


def nome_seguro(x):
    return re.sub(r"[^A-Za-z0-9._-]+", "_", str(x))[:80] or "cap"


def processar(obra, origens, destinos, args, cfg_json):
    """origens: {nome: pasta | URL | lista de URLs}; destinos: {nome: (fonte, capituloId)} (so p/ --enviar)."""
    t_ini = time.time()
    caps = {}
    for nome, origem in origens.items():
        pasta = origem
        destino = os.path.join(args.trabalho, nome, "tiras")
        if isinstance(origem, list) or origem.startswith(("http://", "https://")):
            shutil.rmtree(destino, ignore_errors=True)  # sem sobras de execução anterior
        if isinstance(origem, list):
            pasta = baixar_urls(origem, destino)
        elif origem.startswith(("http://", "https://")):
            pasta = baixar(origem, destino)
        tiras = listar_tiras(pasta)
        esperado = len(origem) if isinstance(origem, list) else 1
        if len(tiras) < esperado:
            # Falhou o download: não traduz nem envia, então o item continua na fila.
            print("[lote] %s: só %d de %d tiras; pulando" % (nome, len(tiras), esperado), flush=True)
            continue
        caps[nome] = tiras
        print("[lote] %s: %d tiras" % (nome, len(tiras)), flush=True)

    dados, regs_por_cap = {}, {}
    for nome, tiras in caps.items():
        blocos, offs_bloco, offs_tira, larguras = montar_blocos(tiras)
        pasta_cap = os.path.join(args.trabalho, nome)
        regioes = fase_mit(blocos, pasta_cap, cfg_json)
        lista = []
        for chave in sorted(regioes):
            regioes[chave] = juntar_regioes(regioes[chave])   # balao partido em linhas vira uma regiao so, antes do Gemini
            for r in regioes[chave]:
                r["hash"] = hash_texto(obra, r["en"])
                lista.append(r)
        dados[nome] = (tiras, blocos, offs_bloco, offs_tira, larguras, regioes, pasta_cap)
        regs_por_cap[nome] = lista
    t_mit = time.time() - t_ini

    chamadas = fase_gemini(obra, regs_por_cap, args)

    for nome, (tiras, blocos, offs_bloco, offs_tira, larguras, regioes, pasta_cap) in dados.items():
        pacote = montar_pacote(obra, nome, tiras, blocos, offs_bloco, offs_tira, larguras, regioes, pasta_cap)
        dest = os.path.join(args.saida, nome)
        os.makedirs(dest, exist_ok=True)
        with open(os.path.join(dest, "pacote.json"), "w", encoding="utf-8") as f:
            json.dump(pacote, f, ensure_ascii=False, separators=(",", ":"))
        print("[pacote] %s: %.2f MB" % (nome, os.path.getsize(os.path.join(dest, "pacote.json")) / 1e6), flush=True)
        if args.enviar:
            enviar_capitulo(destinos[nome][0], destinos[nome][1], os.path.join(dest, "pacote.json"), obra, os.path.join(args.glossarios, obra + ".json"))
    n_tiras = sum(len(v) for v in caps.values())
    tot = time.time() - t_ini
    print("[lote] fim: %d tiras, %d chamada(s) Gemini, mit %.0fs, total %.0fs (%.1fs/tira)" % (n_tiras, chamadas, t_mit, tot, tot / max(1, n_tiras)), flush=True)


def main():
    ap = argparse.ArgumentParser(description="Traduz um lote de capitulos EN->PT-BR (pacote leve).")
    ap.add_argument("--obra", help="slug da obra (glossarios/<obra>.json)")
    ap.add_argument("--cap", action="append", metavar="NOME=PASTA_OU_URL", help="repita por capitulo")
    ap.add_argument("--trabalho", default=os.path.join(AQUI, "trabalho"))
    ap.add_argument("--cache", default=os.path.join(AQUI, "cache"))
    ap.add_argument("--saida", default=None, help="padrao: <trabalho>/pacotes")
    ap.add_argument("--glossarios", default=os.path.join(AQUI, "glossarios"))
    ap.add_argument("--modelos", default=",".join(MODELOS), help="cadeia de modelos Flash (virgula)")
    ap.add_argument("--cfg", default=os.path.join(AQUI, "mit_config.json"))
    ap.add_argument("--fila", action="store_true", help="le a fila do Worker (so itens com urlsPaginas); sozinho so lista, com --enviar traduz e publica cada item")
    ap.add_argument("--enviar", action="store_true", help="apos gerar, envia pacote e glossario ao Worker e tira o item da fila (com --cap exige --fonte)")
    ap.add_argument("--fonte", help="id da fonte do app (ex.: webtoons); necessario com --enviar e --cap")
    args = ap.parse_args()
    if args.enviar and not os.environ.get("TRADUTOR_KEY"):
        ap.error("--enviar exige a variavel de ambiente TRADUTOR_KEY")
    args.modelos = [m for m in args.modelos.split(",") if m]
    args.saida = args.saida or os.path.join(args.trabalho, "pacotes")
    if args.fila and not args.enviar:
        ler_fila()
        return
    os.makedirs(args.saida, exist_ok=True)
    cfg_json = json.load(open(args.cfg, encoding="utf-8"))
    if args.fila:
        por_obra = {}
        for it in ler_fila():
            por_obra.setdefault(it["obra"], []).append(it)
        for obra, itens in por_obra.items():
            nomes = {nome_seguro(i["capituloId"]): i for i in itens}
            processar(obra, {n: i["urlsPaginas"] for n, i in nomes.items()}, {n: (i["fonte"], i["capituloId"]) for n, i in nomes.items()}, args, cfg_json)
        return
    if not args.obra or not args.cap:
        ap.error("--obra e --cap sao obrigatorios (ou use --fila)")
    if args.enviar and not args.fonte:
        ap.error("--enviar com --cap exige --fonte")
    origens = {}
    for item in args.cap:
        nome, _, origem = item.partition("=")
        origens[nome] = origem
    processar(args.obra, origens, {n: (args.fonte, n) for n in origens}, args, cfg_json)


if __name__ == "__main__":
    main()
