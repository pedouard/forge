# Remembers the user's foreground window, waits, then gives focus back to it if the test game took it.
param([int]$Seconds = 25)
Add-Type @"
using System; using System.Runtime.InteropServices;
public class FK {
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
}
"@
$user = [FK]::GetForegroundWindow()
$end = (Get-Date).AddSeconds($Seconds)
$restored = 0
while ((Get-Date) -lt $end) {
  Start-Sleep -Milliseconds 300
  $fg = [FK]::GetForegroundWindow()
  if ($fg -ne $user) {
    $procId = 0; [FK]::GetWindowThreadProcessId($fg, [ref]$procId) | Out-Null
    $p = Get-Process -Id $procId -ErrorAction SilentlyContinue
    if ($p -and $p.ProcessName -like 'java*') { [FK]::SetForegroundWindow($user) | Out-Null; $restored++ }
  }
}
"focus restored $restored time(s)"
