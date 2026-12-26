Option Explicit
' Roda traduzir-fila.ps1 sem janela nenhuma (regra: nunca chamar powershell.exe direto). Log em %LOCALAPPDATA%\leitor-manga-tradutor.
Dim fso, sh, pasta
Set fso = CreateObject("Scripting.FileSystemObject")
Set sh = CreateObject("WScript.Shell")
pasta = fso.GetParentFolderName(WScript.ScriptFullName)
sh.Run "powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File """ & pasta & "\traduzir-fila.ps1""", 0, False