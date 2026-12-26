import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import traduzir_lote as t


def test_pula_pontuacao_e_onomatopeia():
    assert not t.deve_traduzir("...") and not t.deve_traduzir("?!") and not t.deve_traduzir("AAAAH")
    assert not t.deve_traduzir("HA HA HA") and not t.deve_traduzir("BANG!")
    assert t.deve_traduzir("Wait, Lady Elaine?!") and t.deve_traduzir("OH")


def test_corte_em_faixa_lisa_e_nunca_no_texto():
    n = 9000
    lisa = [False] * n
    for a, b in ((2700, 2760), (5500, 5530), (8000, 8100)):
        for i in range(a, b):
            lisa[i] = True
    c = t.achar_cortes(lisa)
    assert c == [2729, 5514] and all(lisa[x] for x in c)


def test_corte_seco_sem_faixa():
    assert t.achar_cortes([False] * 7000) == [2800, 5600]


def test_hash_estavel():
    assert t.hash_texto("o", " Hi  there ") == t.hash_texto("o", "HI THERE") != t.hash_texto("x", "HI THERE")


def test_filtrar_fila_so_com_urls():
    ok, ign = t.filtrar_fila([{"fonte": "f", "capituloId": "1", "urlsPaginas": ["https://x/1"]}, {"fonte": "f", "capituloId": "2"}, {"fonte": "f", "capituloId": "3", "urlsPaginas": []}])
    assert [i["capituloId"] for i in ok] == ["1"] and [i["capituloId"] for i in ign] == ["2", "3"]


def test_enviar_capitulo_put_pacote_glossario_e_delete(tmp_path, monkeypatch):
    chamadas = []
    monkeypatch.setattr(t, "_api", lambda m, c, corpo=None: chamadas.append((m, c, corpo)) or {})
    (tmp_path / "p.json").write_text('{"paginas":[]}', encoding="utf-8")
    (tmp_path / "g.json").write_text('{"termos":{"a":"b"}}', encoding="utf-8")
    t.enviar_capitulo("web toons", "c1", str(tmp_path / "p.json"), "obra", str(tmp_path / "g.json"))
    assert chamadas == [("PUT", "/api/traducao/pacote/web%20toons/c1", {"paginas": []}),
                        ("PUT", "/api/traducao/glossario/obra", {"termos": {"a": "b"}}),
                        ("DELETE", "/api/traducao/fila", {"fonte": "web toons", "capituloId": "c1"})]


# ----------------------------------------------------------------------------- correcoes de 08/12/2026
import json
import numpy as np
from PIL import Image


def _salvar(tmp_path, nome, w, h, cor):
    p = tmp_path / nome
    Image.fromarray(np.full((h, w, 3), cor, dtype=np.uint8)).save(p)
    return str(p)


def test_linhas_lisas_em_pedacos_igual_ao_calculo_inteiro():
    rng = np.random.default_rng(1)
    a = rng.integers(0, 256, (700, 90, 3), dtype=np.uint8)
    a[100:300] = 255
    a[400:410, :, 0] = 7
    ref = a.astype(np.float64).std(axis=1).max(axis=1) < t.STD_UNIFORME
    assert (t.linhas_lisas(a, pedaco=64) == ref).all() and t.linhas_lisas(a, pedaco=64)[100:300].all()
    assert not t.linhas_lisas(a)[0]


def test_agrupar_por_largura():
    assert t.agrupar_por_largura([720, 720, 2560, 720, 720]) == [(0, 2), (2, 3), (3, 5)]
    assert t.agrupar_por_largura([5]) == [(0, 1)] and t.agrupar_por_largura([]) == []


def test_montar_blocos_largura_real_sem_padding(tmp_path):
    tiras = [_salvar(tmp_path, "0.png", 300, 100, 255), _salvar(tmp_path, "1.png", 300, 50, 255),
             _salvar(tmp_path, "2.png", 500, 80, 255), _salvar(tmp_path, "3.png", 300, 60, 255)]
    blocos, offs_bloco, offs_tira, larguras = t.montar_blocos(tiras)
    assert larguras == [300, 300, 500, 300] and offs_tira == [0, 100, 150, 230, 290]
    assert [b.shape[1] for b in blocos] == [300, 500, 300] and offs_bloco == [0, 150, 230]
    assert [b.shape[0] for b in blocos] == [150, 80, 60]


def test_pacote_grava_largura_real_de_cada_pagina(tmp_path):
    tiras = [_salvar(tmp_path, "0.png", 300, 100, 255), _salvar(tmp_path, "1.png", 500, 80, 255)]
    blocos, ob, ot, lg = t.montar_blocos(tiras)
    pasta = tmp_path / "cap"
    (pasta / "limpo").mkdir(parents=True)
    for i, b in enumerate(blocos):
        Image.fromarray(b).save(pasta / "limpo" / ("b%03d.png" % i))
    reg = {"b001": [{"en": "HI", "pt": "OI", "hash": "h", "x0": 50, "y0": 10, "x1": 200, "y1": 40, "font_size": 20, "fg": [0, 0, 0], "bg": [255, 255, 255], "angulo": 0.0}]}
    p = t.montar_pacote("o", "c", tiras, blocos, ob, ot, lg, reg, str(pasta))
    assert [(pg["w"], pg["h"]) for pg in p["paginas"]] == [(300, 100), (500, 80)]
    assert len(p["paginas"][1]["regioes"]) == 1 and not p["paginas"][0]["regioes"]


def test_validar_resposta_schema_e_faltantes():
    resp = {"traducoes": [{"id": 1, "pt": " oi "}, {"id": "2", "pt": "tchau"}, {"id": 3, "pt": ""}, {"id": 9, "pt": "fora"},
                          {"id": 1, "pt": "repetido"}, "lixo", {"pt": "sem id"}, {"id": True, "pt": "bool"}]}
    ok, faltam = t.validar_resposta(resp, {1, 2, 3, 4})
    assert ok == {1: "oi", 2: "tchau"} and faltam == {3, 4}
    assert t.validar_resposta({}, {1}) == ({}, {1}) and t.validar_resposta(None, {1}) == ({}, {1})
    assert t.validar_resposta({"traducoes": "x"}, {1}) == ({}, {1})


def test_prompt_pede_todos_os_ids():
    p = t.montar_prompt("o", {"termos": {}}, "regras", {"c1": [(0, "A"), (1, "B")], "c2": [(2, "C")]})
    assert "exatamente 3 falas" in p and "[0, 1, 2]" in p and "3 itens" in p


def test_glossario_obra_nova_remoto_e_mescla(tmp_path):
    caminho = str(tmp_path / "x.json")
    g = t.carregar_glossario("x", caminho)                                   # sem arquivo e sem remoto: vazio
    assert g == {"obra": "x", "termos": {}}
    g = t.carregar_glossario("x", caminho, lambda: {"termos": {"Elaine": "Elaine"}})   # nao sobrescreve o que o Worker tem
    assert g["termos"] == {"Elaine": "Elaine"} and g["obra"] == "x"
    def cai():
        raise OSError("rede")
    assert t.carregar_glossario("x", caminho, cai)["termos"] == {}
    assert t.carregar_glossario("x", caminho, lambda: {})["termos"] == {}    # Worker devolve {} (obra nova)
    n = t.mesclar_glossario(g, [{"en": "Duke", "pt": "Duque"}, {"en": "Elaine", "pt": "Elena"}, {"en": "", "pt": "x"}, "lixo", {"en": "Y"}])
    assert n == 1 and g["termos"] == {"Elaine": "Elaine", "Duke": "Duque"}
    (tmp_path / "x.json").write_text('{"obra":"x","termos":{"a":"b"}}', encoding="utf-8")
    assert t.carregar_glossario("x", caminho, cai)["termos"] == {"a": "b"}   # local tem prioridade


def test_agrupar_recortes_margem_fusao_e_multiplo_de_8():
    r = t.agrupar_recortes([(100, 100, 150, 130)], (1000, 720), margem=64)
    (x0, y0, x1, y1), = r
    assert x0 <= 36 and y0 <= 36 and x1 >= 214 and y1 >= 194 and (x1 - x0) % 8 == 0 and (y1 - y0) % 8 == 0
    assert len(t.agrupar_recortes([(10, 10, 50, 50), (60, 60, 90, 90)], (1000, 720), margem=64)) == 1   # margens se tocam
    assert len(t.agrupar_recortes([(10, 10, 50, 50), (10, 800, 50, 840)], (1000, 720), margem=64)) == 2
    for x0, y0, x1, y1 in t.agrupar_recortes([(0, 0, 20, 20), (700, 990, 720, 1000)], (1000, 720), margem=96):
        assert 0 <= x0 < x1 <= 720 and 0 <= y0 < y1 <= 1000


def test_baixar_json_em_paralelo_mantem_ordem(tmp_path, monkeypatch):
    urls = ["https://x/%d.jpg" % i for i in range(20)]
    class R:
        def __init__(s, d): s.d = d
        def read(s): return s.d
    def fake(req, timeout=0):
        u = req.full_url
        return R(json.dumps(urls).encode() if u.endswith("lista.json") else u.encode())
    monkeypatch.setattr(t.urllib.request, "urlopen", fake)
    d = t.baixar("https://x/lista.json", str(tmp_path / "d"))
    arqs = t.listar_tiras(d)
    assert len(arqs) == 20 and open(arqs[7], "rb").read() == b"https://x/7.jpg"


def test_requisitos_offline_sem_git_nem_opcoes():
    import colab_setup as c
    txt = ("networkx==3.7\n# comentario\ntorch==2.14.1 # nota\npydensecrf @ git+https://github.com/x/y.git@fix\n"
           "--extra-index-url https://exemplo/simple/\nlangcodes[data]==3.5.1\n\n")
    assert c.requisitos_offline(txt) == "networkx==3.7\ntorch==2.14.1\npydensecrf\nlangcodes[data]==3.5.1\n"


def test_fila_com_enviar_processa_cada_obra(monkeypatch, tmp_path):
    itens = [{"fonte": "f", "capituloId": "c 1", "obra": "o1", "urlsPaginas": ["u1"]},
             {"fonte": "f", "capituloId": "c2", "obra": "o1", "urlsPaginas": ["u2"]},
             {"fonte": "g", "capituloId": "c3", "obra": "o2", "urlsPaginas": ["u3"]}]
    chamadas = []
    monkeypatch.setattr(t, "ler_fila", lambda: itens)
    monkeypatch.setattr(t, "processar", lambda obra, orig, dest, args, cfg: chamadas.append((obra, orig, dest)))
    monkeypatch.setenv("TRADUTOR_KEY", "x")
    monkeypatch.setattr(sys, "argv", ["t", "--fila", "--enviar", "--trabalho", str(tmp_path), "--cfg", str(tmp_path / "c.json")])
    (tmp_path / "c.json").write_text("{}", encoding="utf-8")
    t.main()
    assert [c[0] for c in chamadas] == ["o1", "o2"]
    assert chamadas[0][1] == {"c_1": ["u1"], "c2": ["u2"]} and chamadas[0][2]["c_1"] == ("f", "c 1")


# ----------------------------------------------------------------------------- melhorias de 08/12/2026 (v2)
def _r(x0, y0, x1, y1, en, fs=40):
    return {"en": en, "x0": x0, "y0": y0, "x1": x1, "y1": y1, "font_size": fs, "fg": [0, 0, 0], "bg": [255, 255, 255], "angulo": 0.0}


def test_ruido_e_baixa_confianca_ficam_originais():
    assert not t.deve_traduzir("ee") and not t.deve_traduzir("......") and not t.deve_traduzir("...!?")
    assert not t.deve_traduzir("OH NO", prob=0.1) and t.deve_traduzir("OH NO", prob=0.9) and t.deve_traduzir("OH NO")
    assert t.deve_traduzir("...BUT") and t.deve_traduzir("it...")


def test_juntar_balao_linhas_separadas_na_ordem_de_leitura():
    a, b, c = _r(100, 200, 300, 240, "EU NAO QUERO"), _r(120, 100, 280, 140, "BUT"), _r(110, 150, 290, 190, "it...")
    j = t.juntar_regioes([a, b, c])
    assert len(j) == 1 and j[0]["en"] == "BUT it... EU NAO QUERO"
    assert (j[0]["x0"], j[0]["y0"], j[0]["x1"], j[0]["y1"]) == (100, 100, 300, 240)


def test_nao_junta_baloes_distantes_ou_lado_a_lado():
    longe = [_r(100, 100, 300, 140, "A B"), _r(100, 200, 300, 240, "C D")]       # vao 60 > 0,6 x 40
    lado = [_r(0, 100, 100, 140, "A B"), _r(120, 100, 300, 140, "C D")]          # sem sobreposicao horizontal
    assert len(t.juntar_regioes(longe)) == 2 and len(t.juntar_regioes(lado)) == 2
    assert [r["en"] for r in t.juntar_regioes([_r(0, 0, 50, 20, "X Y")])] == ["X Y"]


def test_versao_do_prompt_muda_o_hash():
    assert t.hash_texto("o", "HI", "1") != t.hash_texto("o", "HI", "2") and t.hash_texto("o", "HI") == t.hash_texto("o", "hi", t.PROMPT_VERSAO)


def test_regras_tem_os_exemplos_do_artur():
    r = open(os.path.join(t.AQUI, "regras_estilo.md"), encoding="utf-8").read()
    for pt in ("QUE BARULHO.", "ODEIO ISSO...", "RESPIRAR FICOU MAIS FÁCIL DEPOIS DE DORMIR BEM."):
        assert pt in r



def test_sem_torch_tira_so_os_tres_pacotes():
    import colab_setup as c
    txt = "torch==2.14.1\ntorchvision==0.29.1\ntorchaudio\ntorch-summary==1.4.5\nopen_clip_torch==3.3.0\n--extra-index-url https://x/simple/\nnumpy==2.5.4\n"
    assert c.sem_torch(txt) == "torch-summary==1.4.5\nopen_clip_torch==3.3.0\n--extra-index-url https://x/simple/\nnumpy==2.5.4\n"


def test_pins_do_report_so_o_instalado_sem_torch():
    import json, colab_setup as c
    rep = json.dumps({"install": [
        {"metadata": {"name": "numpy", "version": "2.5.4"}, "download_info": {"url": "https://x/numpy.whl"}},
        {"metadata": {"name": "torch", "version": "2.14.1"}, "download_info": {"url": "https://x/torch.whl"}},
        {"metadata": {"name": "nvidia-cudnn-cu13", "version": "9"}, "download_info": {"url": "https://x/n.whl"}},
        {"metadata": {"name": "pydensecrf", "version": "1.0"}, "download_info": {"url": "https://github.com/a/pydensecrf", "vcs_info": {"vcs": "git", "commit_id": "abc"}}}]})
    assert c.pins_do_report(rep, "torch==2\n--extra-index-url https://r/simple/\n") == \
        "--extra-index-url https://r/simple/\nnumpy==2.5.4\npydensecrf @ git+https://github.com/a/pydensecrf@abc\n"


def test_linhas_uteis_tira_barras_e_limita():
    import colab_setup as c
    txt = "Collecting x\r\n  \u2501\u2501\u2501 1/2 MB\r\n 50%|#####| 5/10\r\n[setup] ok\r\n"
    assert c.linhas_uteis(txt) == ["Collecting x", "[setup] ok"]
    muitas = "\n".join("l%d" % i for i in range(100))
    r = c.linhas_uteis(muitas, 5)
    assert r[0].startswith("[pc] ...") and r[1:] == ["l95", "l96", "l97", "l98", "l99"]
    assert c.linhas_uteis("") == []


def test_acompanhar_erra_se_sessao_some_ou_log_para(monkeypatch, tmp_path):
    import pytest, colab_setup as c
    monkeypatch.setattr(c.time, "sleep", lambda s: None)
    monkeypatch.setattr(c, "ler_log_vm", lambda *a: None)          # consultas falham
    monkeypatch.setattr(c, "sessao_viva", lambda s: False)         # e a sessao sumiu
    with pytest.raises(SystemExit, match="sumiu"):
        c.acompanhar("x", str(tmp_path), "/l", "FIM", 3000, 600, "setup", c.time.time())
    monkeypatch.setattr(c, "ler_log_vm", lambda *a: (0, ""))       # sessao ok, log mudo
    monkeypatch.setattr(c, "sessao_viva", lambda s: True)
    t = iter([0, 0, 0, 0, 1000, 1000, 1000, 1000, 1000, 1000])
    monkeypatch.setattr(c.time, "time", lambda: next(t, 1000))
    with pytest.raises(SystemExit, match="sem nenhuma linha"):
        c.acompanhar("x", str(tmp_path), "/l", "FIM", 3000, 600, "lote", 0)


def test_acompanhar_termina_na_marca(monkeypatch, tmp_path):
    import colab_setup as c
    monkeypatch.setattr(c.time, "sleep", lambda s: None)
    respostas = iter([(10, "[setup] a\n"), (30, "pip\nSETUP_FIM\n")])
    monkeypatch.setattr(c, "ler_log_vm", lambda *a: next(respostas))
    assert "SETUP_FIM" in c.acompanhar("x", str(tmp_path), "/l", "SETUP_FIM", 3000, 600, "setup", c.time.time())
