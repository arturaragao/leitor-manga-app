# Traduzir fila agora: cria a sessao do Colab, roda colab_setup.py + traduzir_lote.py --fila --enviar, encerra a sessao SEMPRE.
# Chaves: so das variaveis de usuario GEMINI_API_KEY e TRADUTOR_KEY, passadas por `colab exec --env`; nunca impressas nem gravadas.
# Log: %LOCALAPPDATA%\leitor-manga-tradutor\traduzir-fila-<data>.log. Normalmente chamado por traduzir-fila-oculto.vbs (sem janela).
param([string]$Sessao = "manga", [int]$LimiteMin = 120)
$ErrorActionPreference = "Stop"
$tradutor = Split-Path -Parent $PSScriptRoot
$pastaLog = Join-Path $env:LOCALAPPDATA "leitor-manga-tradutor"
New-Item -ItemType Directory -Force $pastaLog | Out-Null
$log = Join-Path $pastaLog ("traduzir-fila-{0}.log" -f (Get-Date -Format "yyyyMMdd-HHmmss"))
$env:PYTHONIOENCODING = "utf-8"; $env:PYTHONUTF8 = "1"; $env:MSYS_NO_PATHCONV = "1"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$gemini = [Environment]::GetEnvironmentVariable("GEMINI_API_KEY", "User")
$chave = [Environment]::GetEnvironmentVariable("TRADUTOR_KEY", "User")
if (-not $env:JUJU_WORKER_URL) { throw "Defina JUJU_WORKER_URL" }
$worker = $env:JUJU_WORKER_URL.TrimEnd("/")
$utf8 = New-Object Text.UTF8Encoding($false)

function Write-Log([string]$t) {
    foreach ($k in @($gemini, $chave)) { if ($k) { $t = $t.Replace($k, "***") } }   # rede de seguranca: chave nunca vai pro log
    [IO.File]::AppendAllText($log, ("{0:HH:mm:ss} {1}`r`n" -f (Get-Date), $t), $utf8)
}

function Show-Toast([string]$titulo, [string]$texto) {
    Write-Log "[toast] $titulo - $texto"
    try {
        [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
        [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
        $esc = { param($s) [Security.SecurityElement]::Escape($s) }
        $xml = New-Object Windows.Data.Xml.Dom.XmlDocument
        $xml.LoadXml("<toast><visual><binding template='ToastGeneric'><text>$(& $esc $titulo)</text><text>$(& $esc $texto)</text></binding></visual></toast>")
        $app = '{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\WindowsPowerShell\v1.0\powershell.exe'
        [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier($app).Show([Windows.UI.Notifications.ToastNotification]::new($xml))
    } catch { Write-Log "[toast] falhou: $($_.Exception.Message)" }
}

# `colab ...` com teto de tempo (padrao 180 s): se pendurar, mata e devolve "[timeout]" (nunca espera para sempre)
function Invoke-Colab([string[]]$a, [int]$Teto = 180) {
    $o = [IO.Path]::GetTempFileName(); $e = [IO.Path]::GetTempFileName()
    try {
        $arg = ($a | ForEach-Object { if ($_ -match '[\s"]') { '"' + ($_ -replace '"', '\"') + '"' } else { $_ } }) -join " "
        $p = Start-Process -FilePath "colab" -ArgumentList $arg -NoNewWindow -PassThru -RedirectStandardOutput $o -RedirectStandardError $e
        if (-not $p.WaitForExit($Teto * 1000)) { try { Stop-Process -Id $p.Id -Force } catch {}; return "[timeout] colab $($a[0]) passou de $Teto s" }
        $saida = (Get-Content $o -Raw -Encoding UTF8) + (Get-Content $e -Raw -Encoding UTF8)
        return ($saida -replace "\x1b\[[0-9;]*m", "")
    } finally { Remove-Item $o, $e -ErrorAction SilentlyContinue }
}

$criou = $false
$feitos = 0
try {
    if (-not $gemini -or -not $chave) { throw "faltam as variaveis de usuario GEMINI_API_KEY e/ou TRADUTOR_KEY" }
    $fila = Invoke-RestMethod -Uri "$worker/api/traducao/fila" -Headers @{ "X-Tradutor-Key" = $chave; "User-Agent" = "tradutor-fila" } -TimeoutSec 60
    $itens = @($fila.itens | Where-Object { $_.urlsPaginas -and @($_.urlsPaginas).Count -gt 0 })
    Write-Log ("[fila] {0} item(ns) traduzivel(is) de {1}" -f $itens.Count, @($fila.itens).Count)
    if ($itens.Count -eq 0) { Show-Toast "Tradutor de manga" "Fila vazia, nada a traduzir."; exit 0 }

    # 1) sessao + Drive + instalacao (colab_setup.py cria a sessao se nao existir)
    $criou = $true
    # Sem Google Drive por padrao (decidido: o cache no Drive ganha pouco e pede autorizacao). TRADUTOR_USAR_DRIVE=1 liga.
    $argsSetup = @((Join-Path $tradutor "colab_setup.py"), "--sessao", $Sessao)
    if ($env:TRADUTOR_USAR_DRIVE -ne "1") { $argsSetup += "--sem-drive" }
    Write-Log "[setup] colab_setup.py $($argsSetup[1..($argsSetup.Count-1)] -join ' ')"
    $ErrorActionPreference = "Continue"   # stderr do python (mensagem de erro) nao pode virar excecao antes de ir ao log
    $ult = ""
    & python @argsSetup 2>&1 | ForEach-Object { Write-Log "$_"; if ("$_".Trim()) { $ult = "$_" } }
    $rcSetup = $LASTEXITCODE
    $ErrorActionPreference = "Stop"
    if ($rcSetup -ne 0) { throw "colab_setup.py falhou: $ult" }

    # (so para teste) TRADUTOR_TESTE_TIRAS=<pasta>: sobe as imagens para /content/teste_tiras (itens da fila com urlsPaginas file:///content/teste_tiras/...)
    if ($env:TRADUTOR_TESTE_TIRAS) {
        $mk = Join-Path $pastaLog "mk.py"
        [IO.File]::WriteAllText($mk, "import os`nos.makedirs('/content/teste_tiras', exist_ok=True)`n", $utf8)
        Invoke-Colab @("exec", "-s", $Sessao, "-f", $mk) | Out-Null
        foreach ($f in Get-ChildItem $env:TRADUTOR_TESTE_TIRAS -File) { Invoke-Colab @("upload", "-s", $Sessao, $f.FullName, "/content/teste_tiras/$($f.Name)") | Out-Null }
        Write-Log "[teste] tiras de teste enviadas"
    }

    # 2) dispara traduzir_lote.py por nohup na VM (chaves via --env, nao no arquivo)
    $run = Join-Path $pastaLog "run.py"
    $py = @'
import os, subprocess
os.makedirs('/content/trabalho', exist_ok=True)
tm = '/content/drive/MyDrive/leitor-manga-tradutor/tm' if os.path.isdir('/content/drive/MyDrive') else '/content/tm'
os.makedirs(tm, exist_ok=True)
cmd = ("cd /content/tr && PYTHONPATH=/content/mit PYTHONUNBUFFERED=1 python -u traduzir_lote.py --fila --enviar "
       "--trabalho /content/trabalho --cache " + tm + " --glossarios /content/tr/glossarios > /content/lote.log 2>&1; echo LOTE_RC=$? >> /content/lote.log")
open('/content/lote.log', 'w').close()
subprocess.Popen(['nohup', 'sh', '-c', cmd], start_new_session=True, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
print('lancado')
'@
    [IO.File]::WriteAllText($run, $py, $utf8)
    $o = Invoke-Colab @("exec", "-s", $Sessao, "--env", "GEMINI_API_KEY=$gemini", "--env", "TRADUTOR_KEY=$chave", "-f", $run)
    if ($o -notmatch "lancado") { throw "nao consegui disparar o lote na VM: $($o.Substring([Math]::Max(0, $o.Length - 300)))" }
    Write-Log "[lote] disparado"

    # 3) acompanha o log da VM
    # colab_setup.py --acompanhar: exec curto a cada ~20 s, tail do log, confere que a sessao vive; erro se a sessao sumir,
    # o log parar (--sem-progresso) ou estourar o teto (--limite). Nada espera para sempre.
    $rc = $null
    $ult = "(nenhuma saida)"
    $ErrorActionPreference = "Continue"
    & python (Join-Path $tradutor "colab_setup.py") --sessao $Sessao --acompanhar /content/lote.log --fim "LOTE_RC=" --limite ($LimiteMin * 60) --sem-progresso 900 2>&1 | ForEach-Object {
        $l = "$_"; Write-Log "[vm] $l"; $ult = $l
        if ($l -match "^\[enviar\] .* enviado") { $feitos++ }
        if ($l -match "^LOTE_RC=(\d+)") { $rc = [int]$Matches[1] }
    }
    $ErrorActionPreference = "Stop"
    if ($null -eq $rc) { throw "acompanhamento do lote falhou: $ult" }
    if ($rc -ne 0) { throw "traduzir_lote.py terminou com erro (codigo $rc)" }
    Show-Toast "Tradutor de manga" ("{0} capitulo(s) traduzido(s)" -f $feitos)
} catch {
    Write-Log "[erro] $($_.Exception.Message)"
    Show-Toast "Tradutor de manga: erro" ("{0} (traduzidos: {1}). Log: {2}" -f $_.Exception.Message, $feitos, (Split-Path -Leaf $log))
    $script:falhou = $true
} finally {
    if ($criou) {
        $o = Invoke-Colab @("stop", "-s", $Sessao)
        Write-Log ("[sessao] stop: " + $o.Trim())
    }
}
if ($script:falhou) { exit 1 }
