# Cria o atalho "Traduzir fila (manga)" na Area de Trabalho (wscript.exe //B //Nologo traduzir-fila-oculto.vbs). Rode uma vez.
$vbs = Join-Path $PSScriptRoot "traduzir-fila-oculto.vbs"
$desk = [Environment]::GetFolderPath("Desktop")
$lnk = Join-Path $desk ("Traduzir fila (mang" + [char]0xE1 + ").lnk")
$sc = (New-Object -ComObject WScript.Shell).CreateShortcut($lnk)
$sc.TargetPath = Join-Path $env:WINDIR "System32\wscript.exe"
$sc.Arguments = '//B //Nologo "' + $vbs + '"'
$sc.WorkingDirectory = $PSScriptRoot
$sc.IconLocation = Join-Path $env:WINDIR "System32\shell32.dll,13"
$sc.Description = "Traduz a fila de capitulos no Colab e avisa no fim"
$sc.Save()
"Atalho criado: $lnk"
