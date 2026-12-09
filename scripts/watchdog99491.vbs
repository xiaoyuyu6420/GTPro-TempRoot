' Launch scripts\watchdog99491.ps1 hidden at user logon (optional).
' Copy this file next to watchdog99491.ps1, then create a shortcut to it in
' shell:startup (Win+R -> shell:startup).
Set fso = CreateObject("Scripting.FileSystemObject")
Set sh = CreateObject("WScript.Shell")
ps1 = fso.GetParentFolderName(WScript.ScriptFullName) & "\watchdog99491.ps1"
sh.Run "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File """ & ps1 & """", 0, False
