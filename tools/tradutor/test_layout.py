import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import layout  # noqa: E402

medir_fake = lambda t, tam: len(t) * tam * 0.5  # largura proporcional ao nº de caracteres
medir_real = layout.medidor_pil()


def palavras_do_resultado(r):
    return [p for l in r["linhas"] for p in l["texto"].split(" ")]


def test_assustou_nunca_quebra():
    # caixa estreita: "ASSUSTOU" (8 letras) só cabe reduzindo a fonte
    for medir in (medir_fake, medir_real):
        r = layout.ajustar("você me assustou", 60, 120, 40, medir)
        assert "ASSUSTOU" in palavras_do_resultado(r)
        assert all("ASSUST" != p and "OU" != p for p in palavras_do_resultado(r))
        for l in r["linhas"]:
            assert medir(l["texto"], r["tam"]) <= 60 + 0.5


def test_palavras_preservadas_na_ordem():
    t = "EU NÃO ACREDITO QUE VOCÊ FEZ ISSO COMIGO"
    r = layout.ajustar(t, 200, 100, 30, medir_real)
    assert palavras_do_resultado(r) == t.split(" ")


def test_reduz_fonte_quando_palavra_nao_cabe():
    r = layout.ajustar("EXTRAORDINARIAMENTE", 100, 60, 40, medir_fake)
    assert r["tam"] < 40
    assert medir_fake("EXTRAORDINARIAMENTE", r["tam"]) <= 100 - 2 * 100 * layout.MARGEM + 0.5


def test_fonte_mantida_quando_cabe():
    r = layout.ajustar("OI", 300, 100, 30, medir_real)
    assert r["tam"] == 30 and len(r["linhas"]) == 1


def test_espaco_depois_de_virgula_e_ponto():
    assert layout.preparar_texto("oi,tudo bem?sim.claro") == "OI, TUDO BEM? SIM. CLARO"
    assert layout.preparar_texto("custa 1,5 e 3.14") == "CUSTA 1,5 E 3.14"
    assert layout.preparar_texto("espera...não") == "ESPERA... NÃO"


def test_maiusculas_e_acentos():
    assert layout.preparar_texto("  não  é   você ") == "NÃO É VOCÊ"


def test_linhas_centralizadas_na_caixa():
    r = layout.ajustar("UMA FRASE UM POUCO MAIS LONGA", 200, 150, 28, medir_real)
    assert all(abs(l["cx"] - 100) < 1e-6 for l in r["linhas"])
    cys = [l["cy"] for l in r["linhas"]]
    assert abs((cys[0] + cys[-1]) / 2 - 75) < 1e-6
    assert cys == sorted(cys)


def test_balanceia_linhas():
    # 4 palavras iguais em caixa que comporta 3 por linha: 2+2, não 3+1
    r = layout.ajustar("AAAA BBBB CCCC DDDD", 140, 200, 20, medir_fake)
    assert [len(l["texto"].split(" ")) for l in r["linhas"]] == [2, 2]


def test_texto_vazio():
    r = layout.ajustar("", 100, 50, 20, medir_fake)
    assert r["linhas"] == []
