# tools/tradutor (etapa 1)

Tradutor EN->PT-BR de manhwa em lote. Só o `traduzir_lote.py` roda no Colab (GPU T4); o resto roda em qualquer PC.

- `colab_setup.py`: prepara a VM (cache no Drive). `traduzir_lote.py`: corte em faixas lisas -> detecção/OCR/inpaint (manga-image-translator) -> **1 chamada Gemini** para o lote -> `pacote.json` por capítulo.
- `layout.py` + `test_layout.py`: quebra e tamanho do texto (Gochi Hand, MAIÚSCULAS, nunca parte palavra). `python -m pytest test_layout.py`.
- `previa.py`: `python previa.py pacote.json PASTA_ORIGINAIS PASTA_SAIDA` gera JPGs de conferência (referência do render para o Kotlin).
- `regras_estilo.md` (vai no prompt), `glossarios/<obra>.json` (termos; o Gemini devolve entradas novas), `mit_config.json` (config validada na POC).
- Saídas grandes ficam fora do repo (`trabalho/`, `cache/` no `.gitignore`): `cache/tm.json` (memória de tradução por hash), `trabalho/uso.jsonl` (chamadas e tokens), `trabalho/pacotes/<cap>/pacote.json`.

## Rodar no Colab (fluxo: `colab_setup.py`, depois `traduzir_lote.py --fila --enviar`)
```
export PYTHONIOENCODING=utf-8 PYTHONUTF8=1 MSYS_NO_PATHCONV=1
python colab_setup.py                      # cria a sessao `manga` (T4), monta o Drive, instala (com cache) e sobe os scripts em /content/tr
colab exec -s manga --env GEMINI_API_KEY="$(powershell -NoProfile -c "[Environment]::GetEnvironmentVariable('GEMINI_API_KEY','User')" | tr -d '\r\n')" \
  --env TRADUTOR_KEY="$(powershell -NoProfile -c "[Environment]::GetEnvironmentVariable('TRADUTOR_KEY','User')" | tr -d '\r\n')" -f run.py
# run.py dispara por nohup (nunca no kernel): cd /content/tr && PYTHONPATH=/content/mit python -u traduzir_lote.py --fila --enviar --trabalho ... --cache ... --glossarios ...
colab download ...; colab stop -s manga
```
- `colab_setup.py` usa o torch/torchvision que ja vem no Colab (requirements sem torch/torchvision/torchaudio; `garantir_torch` testa import + CUDA + `nms` e so reinstala os pinados do MIT se falhar). 1a vez instala do zero (pip wheel + install offline + pesos) e grava `MyDrive/leitor-manga-tradutor/cache` (wheels, `mit.tar` com o clone e os modelos); nas seguintes copia do Drive e faz `pip install --no-index --find-links`. `--refazer-cache` regrava. O `colab drivemount` pode pedir autorizacao no navegador: o script para e mostra o comando (rode `colab drivemount -s manga` uma vez e aprove). `--sem-drive` so para teste (cache no disco da VM).
- `--fila --enviar`: le a fila do Worker (so itens com `urlsPaginas`), traduz cada item (baixa as paginas com 8 threads), envia pacote + glossario e tira da fila. `--fila` sozinho so lista. Manual: `--obra <slug> --cap NOME=PASTA_OU_URL [--cap ...] [--enviar --fonte <id>]`.
- `NOME=PASTA` (tiras ordenadas por nome) ou `NOME=URL` (.zip/.cbz, .json com lista de URLs de imagem, ou imagem unica). Tiras de larguras diferentes sao processadas na largura real (grupos consecutivos de mesma largura; sem padding), e o pacote grava `w/h` de cada pagina.
- Inpaint por recortes: LaMa so em volta de cada regiao de texto (margem 96 px, mesma `inpainting_size` 1536; fora da mascara nada muda). `INPAINT_MODO=bloco` volta ao modo antigo (bloco inteiro). Medido no cap. 1 de Your Eternal Lies: mesmo tempo (215 s x 206 s no MIT, o gargalo nao e o inpaint) e resultado igual ou melhor (menos borrao nos fundos claros). OOM da GPU: 1536 -> 1024 -> 768 -> 512 so como ultimo recurso.
- Glossario: obra sem `glossarios/<obra>.json` usa o do Worker (se `TRADUTOR_KEY`) ou nasce vazio; as entradas novas do Gemini criam/atualizam o arquivo e `--enviar` o publica. O prompt lista todos os ids esperados e a resposta e validada (a 2a chamada so cobre o que faltar).
Chaves so do ambiente (GEMINI_API_KEY, TRADUTOR_KEY), nunca impressas nem gravadas.

## Traduzir fila agora (um clique, PC)
- No app: enfileire capitulos (acao na obra ou selecao). No PC: atalho **Traduzir fila (manga)** na Area de Trabalho. Rode `pc/instalar-atalho.ps1` uma vez para cria-lo.
- O atalho roda `pc/traduzir-fila-oculto.vbs` (sem janela) -> `pc/traduzir-fila.ps1`: confere a fila no Worker (vazia: avisa e sai sem criar sessao), cria a sessao T4, roda `colab_setup.py`, dispara `traduzir_lote.py --fila --enviar` na VM (nohup), acompanha o log e **sempre** faz `colab stop` no fim (inclusive em erro). No fim, notificacao do Windows: "N capitulo(s) traduzido(s)" ou o erro.
- Log: `%LOCALAPPDATA%\leitor-manga-tradutor/traduzir-fila-<data>.log`. Chaves: `GEMINI_API_KEY` e `TRADUTOR_KEY` das variaveis de **usuario**, passadas por `colab exec --env`; nunca impressas nem gravadas (o log troca qualquer ocorrencia por `***`).
- Pre-requisito unico: `colab drivemount -s manga` autorizado uma vez no navegador (cache do setup no Drive). Se pedir autorizacao, o toast mostra o erro.
- Colab limita sessoes simultaneas: se houver outra aberta, a criacao falha ("Allocation refused") e o toast avisa.

## Formato do pacote
`{versao, obra, capitulo, fonte, paginas:[{indice, arquivo, w, h, regioes:[{id, x,y,w,h, patch(WebP base64, trecho limpo), caixa_texto{x,y,w,h}, fonte_px, cor, contorno, en, pt, hash}]}]}`.
Coordenadas nas tiras ORIGINAIS. Balão partido entre tiras: a mesma região (mesmo `id`) aparece nas duas páginas, com o patch recortado em cada uma e a mesma caixa em coordenadas da página (pode passar de 0..h); o app desenha o texto nas duas e a página recorta.
