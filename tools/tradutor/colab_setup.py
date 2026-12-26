#!/usr/bin/env python3
"""Prepara a VM do Colab para o traduzir_lote.py, com cache da instalacao no Google Drive.

No PC (cria a sessao, monta o Drive, sobe os scripts e roda o setup na VM):
    python colab_setup.py [--sessao manga] [--gpu T4] [--refazer-cache]
Na VM (chamado pelo modo acima, em segundo plano): python colab_setup.py --vm

Cache em MyDrive/leitor-manga-tradutor/cache: wheels do pip, clone do manga-image-translator + pesos dos modelos (mit.tar).
Primeira vez: instala do zero e grava o cache. Depois: copia do Drive e `pip install --no-index --find-links`.
Se o `colab drivemount` pedir autorizacao no navegador, o script PARA e mostra o comando para voce rodar uma vez.
Nada de segredo aqui: GEMINI_API_KEY e TRADUTOR_KEY so entram depois, no `colab exec --env`.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import time

AQUI = os.path.dirname(os.path.abspath(__file__))
ARQUIVOS = ["traduzir_lote.py", "layout.py", "mit_config.json", "regras_estilo.md", "colab_setup.py"]
DRIVE = "/content/drive"
CACHE = DRIVE + "/MyDrive/leitor-manga-tradutor/cache"
MIT = "/content/mit"
WHEELS = "/content/wheels"
REMOTO = "/content/tr"
LOG = "/content/setup.log"
CACHE_LOCAL = "/content/cache_local"   # so p/ teste (--sem-drive): cache no disco da VM, some com ela


# ----------------------------------------------------------------------------- puro
def sem_torch(texto):
    """requirements.txt do MIT -> sem torch/torchvision/torchaudio (o Colab ja traz, com CUDA casado); o resto fica igual.
    open_clip_torch e torch-summary NAO saem (so o nome exato dos tres pacotes)."""
    return chr(10).join(l for l in texto.splitlines()
                     if not re.match(r"\s*(torch|torchvision|torchaudio)\s*([=<>!~;\[]|$)", l, re.I)) + chr(10)


def pins_do_report(report_json, req_texto):
    """`pip install --report` -> requirements (so o que o pip instalou, sem torch/CUDA): `nome==versao` ou `nome @ git+...@commit`
    (pacote de git), mais as linhas de opcao (--extra-index-url) do requirements original."""
    import json
    saida = [l.strip() for l in req_texto.splitlines() if l.strip().startswith("--")]
    for it in json.loads(report_json).get("install", []):
        nome, ver = it["metadata"]["name"], it["metadata"]["version"]
        if re.match(r"(torch|torchvision|torchaudio|triton|nvidia-)", nome, re.I):
            continue
        vcs = it.get("download_info", {}).get("vcs_info")
        saida.append("%s @ %s+%s@%s" % (nome, vcs["vcs"], it["download_info"]["url"], vcs["commit_id"]) if vcs else "%s==%s" % (nome, ver))
    return chr(10).join(saida) + chr(10)


def requisitos_offline(texto):
    """requirements.txt do MIT -> versao instalavel sem rede: tira opcoes (--extra-index-url) e comentarios e troca a
    dependencia `nome @ git+...` pelo nome (a wheel dela ja esta no cache)."""
    saida = []
    for linha in texto.splitlines():
        linha = linha.split(" #")[0].strip()
        if not linha or linha.startswith(("#", "-")):
            continue
        saida.append(re.sub(r"\s*@\s*\S+.*$", "", linha) if " @ " in linha else linha)
    return "\n".join(saida) + "\n"


# ----------------------------------------------------------------------------- VM
def _sh(cmd, teto=1500, **kw):
    """Roda um comando da VM com teto de tempo (nada fica pendurado para sempre)."""
    print("[setup] $ " + cmd, flush=True)
    subprocess.run(cmd, shell=True, check=True, timeout=teto, **kw)


def _etapa(nome, t0):
    print("[setup] %-28s %6.1fs" % (nome, time.time() - t0), flush=True)


TESTE_TORCH = """import torch, torchvision
from torchvision.ops import nms
assert torch.cuda.is_available(), 'sem CUDA'
nms(torch.tensor([[0., 0, 9, 9]], device='cuda'), torch.tensor([1.], device='cuda'), 0.5)
print('torch', torch.__version__, 'tv', torchvision.__version__, 'cuda', torch.version.cuda)
"""


def garantir_torch(req_original):
    """Depois do pip: se o torch/torchvision do Colab nao funciona na GPU (import, CUDA, op nativa), reinstala os pinados do MIT."""
    r = subprocess.run([sys.executable, "-c", TESTE_TORCH], capture_output=True, text=True)
    if r.returncode == 0:
        print("[setup] torch do Colab OK: " + r.stdout.strip(), flush=True)
        return
    print("[setup] torch do Colab incompativel (%s); reinstalando os pinados" % (r.stderr.strip().splitlines() or ["?"])[-1], flush=True)
    pins = [l.strip() for l in req_original.splitlines() if re.match(r"\s*(torch|torchvision)==", l)]
    extra = [l.split()[1] for l in req_original.splitlines() if l.startswith("--extra-index-url")]
    _sh("pip install --progress-bar off %s %s" % (" ".join(pins), " ".join("--extra-index-url " + e for e in extra)))


def baixar_modelos():
    """Baixa os pesos que a config usa (detector default, ocr 48px, lama_large) para /content/mit/models."""
    sys.path.insert(0, MIT)
    import asyncio
    from manga_translator.config import Detector, Inpainter, Ocr
    from manga_translator import detection, inpainting, ocr

    async def tudo():
        await detection.prepare(Detector.default)
        await ocr.prepare(Ocr.ocr48px, "cpu")
        await inpainting.prepare(Inpainter.lama_large, "cpu")
    asyncio.run(tudo())


def vm(refazer, cache=CACHE):
    t_ini = time.time()
    req_mit = lambda: sem_torch(open(MIT + "/requirements.txt").read())
    if cache == CACHE and not os.path.isdir(DRIVE + "/MyDrive"):
        raise SystemExit("Drive nao montado em %s (rode o modo PC: colab drivemount)" % DRIVE)
    marca = cache + "/ok.txt"
    com_cache = os.path.exists(marca) and not refazer
    print("[setup] modo: %s" % ("COM cache" if com_cache else "SEM cache (vai gravar o cache)"), flush=True)
    os.makedirs(REMOTO, exist_ok=True)
    if com_cache:
        t = time.time()
        _sh("tar xf %s/mit.tar -C /content && rm -rf %s && cp -r %s/wheels %s" % (cache, WHEELS, cache, WHEELS))
        _etapa("copiar do Drive", t)
        t = time.time()
        open("/content/req_offline.txt", "w").write(requisitos_offline(req_mit()))
        try:
            _sh("pip install --progress-bar off --no-index --find-links %s -r /content/req_offline.txt" % WHEELS)
            _etapa("pip install (offline)", t)
        except subprocess.CalledProcessError:   # imagem do Colab mudou: o cache de wheels nao serve, instala da rede
            print("[setup] cache de wheels incompativel com esta VM; instalando da rede", flush=True)
            open("/content/req_online.txt", "w").write(req_mit())
            _sh("pip install --progress-bar off -r /content/req_online.txt")
            _etapa("pip install (online)", t)
        t = time.time()
        garantir_torch(open(MIT + "/requirements.txt").read())
        _etapa("conferir torch", t)
    else:
        t = time.time()
        _sh("rm -rf %s && git clone -q --depth 1 https://github.com/zyddnys/manga-image-translator %s" % (MIT, MIT))
        _etapa("git clone", t)
        t = time.time()
        open("/content/req_online.txt", "w").write(req_mit())
        # instala direto (o torch do Colab ja satisfaz open_clip_torch etc.; `pip wheel -r` baixaria torch + CUDA so para resolver) e
        # guarda no cache so os pacotes que o pip realmente instalou, lidos do --report
        _sh("pip install --progress-bar off -r /content/req_online.txt --report /content/pip_report.json")
        _etapa("pip install (online)", t)
        t = time.time()
        garantir_torch(open(MIT + "/requirements.txt").read())
        _etapa("conferir torch", t)
        guardar = cache == CACHE   # --sem-drive (cache no disco da VM, some com ela): nao gasta tempo montando wheels/cache
        t = time.time()
        if guardar:
            open("/content/req_pins.txt", "w").write(pins_do_report(open("/content/pip_report.json").read(), open("/content/req_online.txt").read()))
            _sh("rm -rf %s && pip wheel -q --no-deps -r /content/req_pins.txt -w %s" % (WHEELS, WHEELS))
            _etapa("wheels p/ o cache", t)
        t = time.time()
        baixar_modelos()
        _etapa("baixar modelos", t)
        if guardar:
            t = time.time()
            os.makedirs(cache, exist_ok=True)
            _sh("rm -rf %s/wheels && cp -r %s %s/wheels && tar cf %s/mit.tar --exclude=.git -C /content mit && sync" % (cache, WHEELS, cache, cache))
            open(marca, "w").write(time.strftime("%Y-%m-%d %H:%M:%S") + "\n")
            _etapa("gravar cache no Drive", t)
    print("[setup] TOTAL %.1fs (%s)" % (time.time() - t_ini, "com cache" if com_cache else "sem cache"), flush=True)
    print("SETUP_FIM", flush=True)


# ----------------------------------------------------------------------------- PC
def colab(*args, timeout=600):
    env = dict(os.environ, PYTHONIOENCODING="utf-8", PYTHONUTF8="1", MSYS_NO_PATHCONV="1")
    try:
        p = subprocess.run(["colab", *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout, env=env)
    except subprocess.TimeoutExpired:   # consulta lenta (VM ocupada): o chamador tenta de novo
        return 124, ""
    return p.returncode, re.sub(r"\x1b\[[0-9;]*m", "", p.stdout + p.stderr)


def exec_py(sessao, codigo, tmp, timeout=300):
    arq = os.path.join(tmp, "_exec.py")
    open(arq, "w", encoding="utf-8", newline="\n").write(codigo)
    return colab("exec", "-s", sessao, "-f", arq, "--timeout", str(timeout), timeout=timeout + 60)


def pc(args):
    import tempfile
    tmp = tempfile.mkdtemp(prefix="colab_setup_")
    s = args.sessao
    t0 = time.time()
    if args.sessao not in colab("sessions")[1]:
        rc, out = colab("new", "-s", s, "--gpu", args.gpu, timeout=300)
        print(out.strip()[-300:])
        if rc:
            raise SystemExit("colab new falhou")
    if not args.sem_drive:
        rc, out = colab("drivemount", "-s", s, timeout=180)
        if rc or re.search(r"https?://|authori[sz]|permit|autoriz|mount failed", out, re.I):
            print(out.strip()[-600:])
            raise SystemExit("O Drive pede autorizacao no navegador. Rode UMA vez, no seu terminal:\n"
                             "  colab drivemount -s %s\ne aprove no navegador; depois rode este script de novo." % s)
        print("[pc] drive montado (%.0fs)" % (time.time() - t0), flush=True)
    rc, out = exec_py(s, "import os\nos.makedirs('%s', exist_ok=True)\nos.makedirs('%s/glossarios', exist_ok=True)\nprint('ok')\n" % (REMOTO, REMOTO), tmp)
    if rc:
        raise SystemExit("nao criou %s na VM: %s" % (REMOTO, out[-300:]))
    for a in ARQUIVOS:                                   # diretorio remoto ja existe (senao o upload da 500)
        rc, out = colab("upload", "-s", s, os.path.join(AQUI, a), "%s/%s" % (REMOTO, a))
        if rc:
            raise SystemExit("upload de %s falhou: %s" % (a, out[-300:]))
    gl = os.path.join(AQUI, "glossarios")
    for a in sorted(os.listdir(gl)) if os.path.isdir(gl) else []:
        colab("upload", "-s", s, os.path.join(gl, a), "%s/glossarios/%s" % (REMOTO, a))
    refazer = (" --refazer-cache" if args.refazer_cache else "") + (" --cache-dir " + CACHE_LOCAL if args.sem_drive else "")
    disparo = ("import subprocess\nsubprocess.Popen(\"nohup python -u %s/colab_setup.py --vm%s > %s 2>&1 &\", shell=True, start_new_session=True,"
               " stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)\nprint('lancado')\n" % (REMOTO, refazer, LOG))
    exec_py(s, disparo, tmp)
    acompanhar(s, tmp, LOG, "SETUP_FIM", args.limite, args.sem_progresso, "setup", t0)
    print("[pc] pronto em %.0fs. Proximo: traduzir_lote.py --fila --enviar (README)." % (time.time() - t0), flush=True)


# ----------------------------------------------------------------------------- acompanhar (PC)
def linhas_uteis(texto, maximo=40):
    """Trecho novo do log da VM -> linhas para mostrar: sem barras de progresso/linhas vazias; no maximo `maximo` (as ultimas)."""
    L = [l.rstrip() for l in re.split(r"[\r\n]+", texto) if l.strip() and "\u2501" not in l and not re.search(r"\d+%\|", l)]
    return (["[pc] ... %d linha(s) omitida(s)" % (len(L) - maximo)] + L[-maximo:]) if len(L) > maximo else L


def ler_log_vm(sessao, tmp, caminho, offset):
    """1 exec curto: devolve (novo_offset, texto) do log a partir do offset em bytes; None se a consulta falhou."""
    cod = ("import os\nf = %r\nd = open(f, 'rb').read()[%d:] if os.path.exists(f) else b''\n"
           "print('@@OFF=%%d' %% (%d + len(d)))\nprint(d.decode('utf-8', 'replace'))\nprint('@@FIM')\n") % (caminho, offset, offset)
    rc, out = exec_py(sessao, cod, tmp, timeout=60)
    if "@@OFF=" not in out or "@@FIM" not in out:
        return None
    cab, _, resto = out.partition("@@OFF=")[2].partition("@@FIM")[0].partition(chr(10))
    return int(cab.strip()), resto


def sessao_viva(sessao):
    """True/False se `colab sessions` respondeu; None se a consulta falhou (nao conta como morta)."""
    rc, out = colab("sessions", timeout=60)
    if rc:
        return None
    return ("[%s]" % sessao) in out


def acompanhar(sessao, tmp, caminho, marca_fim, limite, sem_progresso, nome, t0, intervalo=20):
    """Le o log da VM a cada ~`intervalo` s (exec curto) e mostra o progresso. Sai com SystemExit claro se: a sessao sumir,
    o teto de tempo estourar, ou o log ficar `sem_progresso` s parado. Termina (retorna) quando a linha `marca_fim` aparece."""
    offset, ultimo_novo, falhas, ult_hb = 0, time.time(), 0, time.time()
    while True:
        if time.time() - t0 > limite:
            raise SystemExit("tempo limite de %s (%d s) estourou" % (nome, limite))
        time.sleep(intervalo)
        r = ler_log_vm(sessao, tmp, caminho, offset)
        if r is None:
            falhas += 1
            print("[pc] consulta ao log falhou (%d)" % falhas, flush=True)
            if falhas >= 2 and sessao_viva(sessao) is False:
                raise SystemExit("a sessao %s do Colab sumiu (a VM caiu) durante %s" % (sessao, nome))
            if falhas >= 15:
                raise SystemExit("15 consultas seguidas ao Colab falharam durante %s" % nome)
            continue
        falhas = 0
        offset, texto = r
        if texto.strip():
            ultimo_novo = time.time()
            for l in linhas_uteis(texto):
                print(l, flush=True)
            if "Traceback" in texto and nome == "setup":
                raise SystemExit("setup falhou na VM (veja o traceback acima)")
            if marca_fim in texto:
                return texto
        elif time.time() - ult_hb > 60:
            ult_hb = time.time()
            print("[pc] %s: sem linha nova ha %d s (sessao %s)" % (nome, time.time() - ultimo_novo, "ok" if sessao_viva(sessao) is not False else "SUMIU"), flush=True)
        if time.time() - ultimo_novo > sem_progresso:
            vivo = sessao_viva(sessao)
            raise SystemExit("%s sem nenhuma linha nova ha %d s (sessao %s)" % (nome, sem_progresso, "viva" if vivo else "SUMIU"))
        if time.time() - ult_hb > 120 and sessao_viva(sessao) is False:
            raise SystemExit("a sessao %s do Colab sumiu (a VM caiu) durante %s" % (sessao, nome))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--vm", action="store_true", help="(interno) roda dentro da VM")
    ap.add_argument("--sessao", default="manga")
    ap.add_argument("--gpu", default="T4")
    ap.add_argument("--refazer-cache", action="store_true", help="ignora o cache do Drive e o regrava")
    ap.add_argument("--sem-drive", action="store_true", help="TESTE: cache no disco da VM em vez do Drive (nao persiste)")
    ap.add_argument("--cache-dir", default=CACHE, help="(interno) pasta do cache na VM")
    ap.add_argument("--limite", type=int, default=1800, help="segundos maximos de espera pelo setup/lote (PC)")
    ap.add_argument("--sem-progresso", type=int, default=600, help="erro se o log da VM ficar tantos segundos sem linha nova (PC)")
    ap.add_argument("--acompanhar", metavar="LOG_NA_VM", help="(PC) so acompanha esse log da VM ate a linha --fim (ex.: /content/lote.log --fim LOTE_RC=)")
    ap.add_argument("--fim", default="LOTE_RC=", help="linha que marca o fim no modo --acompanhar")
    a = ap.parse_args()
    if a.vm:
        vm(a.refazer_cache, a.cache_dir)
    elif a.acompanhar:
        import tempfile
        acompanhar(a.sessao, tempfile.mkdtemp(prefix="colab_ac_"), a.acompanhar, a.fim, a.limite, a.sem_progresso, "lote", time.time())
    else:
        pc(a)


if __name__ == "__main__":
    main()
