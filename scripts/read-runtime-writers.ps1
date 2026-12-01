$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
# Read the byte pipe directly. Windows PowerShell's Console.In can retain a
# UTF-8 BOM from .NET callers and then reject otherwise valid JSON.
$reader = New-Object System.IO.StreamReader([Console]::OpenStandardInput(), [System.Text.Encoding]::UTF8, $true)
try { $files = @($reader.ReadToEnd() | ConvertFrom-Json) } finally { $reader.Dispose() }
# Restart Manager is queried only. Never call RmShutdown or RmRestart.
Add-Type -TypeDefinition @'
using System;
using System.Text;
using System.Runtime.InteropServices;
public static class PocketWriterQuery {
  public static DateTime StartTime(System.Runtime.InteropServices.ComTypes.FILETIME value) {
    long ticks = ((long)unchecked((uint)value.dwHighDateTime) << 32) | unchecked((uint)value.dwLowDateTime);
    return DateTime.FromFileTimeUtc(ticks);
  }
  [StructLayout(LayoutKind.Sequential)] public struct UniqueProcess { public uint pid; public System.Runtime.InteropServices.ComTypes.FILETIME started; }
  [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)] public struct ProcessInfo {
    public UniqueProcess process;
    [MarshalAs(UnmanagedType.ByValTStr, SizeConst=256)] public string name;
    [MarshalAs(UnmanagedType.ByValTStr, SizeConst=64)] public string service;
    public uint type, status, session;
    [MarshalAs(UnmanagedType.Bool)] public bool restartable;
  }
  [DllImport("rstrtmgr.dll", CharSet=CharSet.Unicode)] public static extern int RmStartSession(out uint handle, uint flags, StringBuilder key);
  [DllImport("rstrtmgr.dll", CharSet=CharSet.Unicode)] public static extern int RmRegisterResources(uint handle, uint count, string[] files, uint apps, IntPtr processes, uint services, IntPtr names);
  [DllImport("rstrtmgr.dll")] public static extern int RmGetList(uint handle, out uint needed, ref uint count, [In,Out] ProcessInfo[] info, ref uint reasons);
  [DllImport("rstrtmgr.dll")] public static extern int RmEndSession(uint handle);
}
'@
$results = New-Object System.Collections.Generic.List[object]
foreach ($file in $files) {
  [uint32]$handle = 0
  $key = New-Object System.Text.StringBuilder(33)
  if ([PocketWriterQuery]::RmStartSession([ref]$handle, 0, $key) -ne 0) { throw 'Cannot query runtime writer' }
  try {
    if ([PocketWriterQuery]::RmRegisterResources($handle, 1, [string[]]@($file), 0, [IntPtr]::Zero, 0, [IntPtr]::Zero) -ne 0) { throw 'Cannot register runtime file query' }
    [uint32]$needed = 0; [uint32]$count = 0; [uint32]$reasons = 0
    $code = [PocketWriterQuery]::RmGetList($handle, [ref]$needed, [ref]$count, $null, [ref]$reasons)
    if ($code -eq 0) { continue }
    if ($code -ne 234) { throw 'Runtime writer query failed' }
    $items = New-Object 'PocketWriterQuery+ProcessInfo[]' $needed
    $count = $needed
    if ([PocketWriterQuery]::RmGetList($handle, [ref]$needed, [ref]$count, $items, [ref]$reasons) -ne 0) { throw 'Runtime writers changed during query' }
    for ($i = 0; $i -lt $count; $i++) {
      $item = $items[$i]
      $process = Get-Process -Id $item.process.pid -ErrorAction SilentlyContinue
      if ($null -eq $process -or $process.ProcessName -ne 'codex') { continue }
      $start = $process.StartTime.ToUniversalTime()
      if ([Math]::Abs(($start - [PocketWriterQuery]::StartTime($item.process.started)).TotalMilliseconds) -gt 1) { continue }
      $results.Add([pscustomobject]@{path=[string]$file; pid=$process.Id; startedAt=$start.ToString('o'); executable=$process.Path})
    }
  } finally { [void][PocketWriterQuery]::RmEndSession($handle) }
}
ConvertTo-Json -InputObject @($results.ToArray()) -Compress
