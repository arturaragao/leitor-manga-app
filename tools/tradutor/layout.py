"""Referência do layout do texto traduzido (o app Android copia este algoritmo).

Regras: Gochi Hand, MAIÚSCULAS, centralizado; quebra SÓ entre palavras, nunca hifeniza;
se uma palavra não cabe na largura, reduz a fonte; espaço depois de vírgula/ponto; margem interna.

Entrada: texto PT, caixa de texto (w,h em px da página), fonte_px desejada (derivada do original).
Saída: tamanho final, linhas e a posição (centro) de cada linha relativa ao canto da caixa.
Tudo é função pura; `medir(texto, tamanho_px) -> largura_px` é injetável (testes usam medidor falso).
"""
import os
import re

FONTE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fontes", "GochiHand-Regular.ttf")
MARGEM = 0.06            # margem interna: fração da largura/altura da caixa, de cada lado
ESPACAMENTO = 1.0        # altura da linha = tamanho * ESPACAMENTO * ALTURA_LINHA
ALTURA_LINHA = 0.85     # passo de linha = tamanho * 0,85 (Gochi Hand em caixa alta e baixa: maiusculas ~0,56 em)
ALTURA_CAIXA_ALTA = 0.56  # altura das maiúsculas / tamanho (medido no Gochi Hand)
TAM_MIN_ALTURA = 0.6     # só reduz por altura até 60% do tamanho desejado
TAM_ABSOLUTO_MIN = 6     # piso absoluto (só quando a palavra mais longa exige)


def preparar_texto(pt):
    """Maiúsculas, espaços normalizados, espaço depois de vírgula/ponto/etc. quando faltar."""
    t = re.sub(r"\s+", " ", (pt or "").strip()).upper()
    # espaço depois de , . ; : ! ? … quando vem letra logo depois (não mexe em 1,5 / 3.14 / "?!" / "...")
    t = re.sub(r"([,;:!?…])(?=[^\W\d_])", r"\1 ", t)
    t = re.sub(r"(?<=[^\W\d_])([.])(?=[^\W\d_])", r"\1 ", t)
    t = re.sub(r"(\.{2,})(?=[^\W\d_])", r"\1 ", t)
    return t


_fontes = {}


def medidor_pil(caminho=FONTE):
    """Medidor padrão (Pillow). Cacheia a fonte por tamanho."""
    from PIL import ImageFont

    def medir(texto, tam):
        k = (caminho, tam)
        if k not in _fontes:
            _fontes[k] = ImageFont.truetype(caminho, tam)
        return _fontes[k].getlength(texto)

    return medir


def _guloso(palavras, largura, tam, medir):
    linhas, atual = [], ""
    for p in palavras:
        cand = p if not atual else atual + " " + p
        if atual and medir(cand, tam) > largura:
            linhas.append(atual)
            atual = p
        else:
            atual = cand
    if atual:
        linhas.append(atual)
    return linhas


def quebrar(palavras, largura, tam, medir):
    """Quebra entre palavras em linhas balanceadas. None se alguma palavra não cabe."""
    if not palavras:
        return []
    if max(medir(p, tam) for p in palavras) > largura:
        return None
    n = len(_guloso(palavras, largura, tam, medir))
    # balanceia: menor largura que ainda gera o mesmo nº de linhas
    lo = max(medir(p, tam) for p in palavras)
    hi = largura
    melhor = _guloso(palavras, hi, tam, medir)
    for _ in range(14):
        if hi - lo < 1:
            break
        mid = (lo + hi) / 2
        c = _guloso(palavras, mid, tam, medir)
        if len(c) <= n:
            melhor, hi = c, mid
        else:
            lo = mid
    return melhor


def ajustar(texto, caixa_w, caixa_h, fonte_px, medir=None):
    """Retorna dict {tam, linhas:[{texto, cx, cy}], linha_h, excede}.
    cx/cy = centro da linha relativo ao canto sup. esq. da caixa; desenhar com anchor baseline em
    cy + ALTURA_CAIXA_ALTA*tam/2 (centro óptico das maiúsculas)."""
    medir = medir or medidor_pil()
    t = preparar_texto(texto)
    palavras = t.split(" ") if t else []
    mx, my = caixa_w * MARGEM, caixa_h * MARGEM
    util_w, util_h = max(1.0, caixa_w - 2 * mx), max(1.0, caixa_h - 2 * my)
    fonte_px = max(TAM_ABSOLUTO_MIN, int(round(fonte_px)))
    piso_altura = max(TAM_ABSOLUTO_MIN, int(fonte_px * TAM_MIN_ALTURA))
    res = None
    tam = fonte_px
    while tam >= TAM_ABSOLUTO_MIN:
        linhas = quebrar(palavras, util_w, tam, medir)
        if linhas is not None:
            lh = tam * ALTURA_LINHA * ESPACAMENTO
            res = (tam, linhas, lh)
            if len(linhas) * lh <= util_h or tam <= piso_altura:
                break
        tam -= 1
    if res is None:  # palavra gigante: usa o piso, uma palavra por linha (nunca corta palavra)
        tam = TAM_ABSOLUTO_MIN
        res = (tam, palavras, tam * ALTURA_LINHA)
    tam, linhas, lh = res
    total = len(linhas) * lh
    topo = (caixa_h - total) / 2
    out = [{"texto": l, "cx": caixa_w / 2, "cy": topo + (i + 0.5) * lh} for i, l in enumerate(linhas)]
    return {"tam": tam, "linhas": out, "linha_h": lh, "excede": total > util_h + 0.5}
