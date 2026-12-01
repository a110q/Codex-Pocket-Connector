$ErrorActionPreference = 'Stop'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$directory = Join-Path $root ('.private/test-runtime/windows-' + [Guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path $directory)
$writer = $null
try {
  $executable = Join-Path $directory 'codex.exe'
  Add-Type -OutputAssembly $executable -OutputType ConsoleApplication -TypeDefinition @'
using System;
using System.IO;
public static class WriterFixture {
  public static void Main(string[] args) {
    using (var file = new FileStream(args[0], FileMode.Open, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete)) {
      Console.WriteLine("ready");
      Console.ReadLine();
    }
  }
}
'@
  $file = Join-Path $directory ('rollout-' + [char]0x6D4B + [char]0x8BD5 + '.jsonl')
  [IO.File]::WriteAllText($file, '{}')
  $start = New-Object Diagnostics.ProcessStartInfo
  $start.FileName = $executable
  $start.Arguments = '"' + $file + '"'
  $start.UseShellExecute = $false
  $start.RedirectStandardInput = $true
  $start.RedirectStandardOutput = $true
  $writer = [Diagnostics.Process]::Start($start)
  if ($writer.StandardOutput.ReadLine() -ne 'ready') { throw 'Fixture did not acquire the file' }
  $script = Join-Path $root 'scripts/read-runtime-writers.ps1'
  function Query-Writers {
    param([bool]$WithBom = $false)
    $queryStart = New-Object Diagnostics.ProcessStartInfo
    $queryStart.FileName = Join-Path $PSHOME 'powershell.exe'
    $queryStart.Arguments = '-NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "' + $script + '"'
    $queryStart.UseShellExecute = $false
    $queryStart.RedirectStandardInput = $true
    $queryStart.RedirectStandardOutput = $true
    $queryStart.RedirectStandardError = $true
    $query = [Diagnostics.Process]::Start($queryStart)
    try {
      $utf8 = New-Object System.Text.UTF8Encoding($false)
      $bytes = $utf8.GetBytes((ConvertTo-Json -InputObject @($file) -Compress))
      if ($WithBom) { $bytes = [byte[]](0xEF, 0xBB, 0xBF) + $bytes }
      $query.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length)
      $query.StandardInput.BaseStream.Flush()
      $query.StandardInput.Close()
      $output = $query.StandardOutput.ReadToEnd()
      $errors = $query.StandardError.ReadToEnd()
      if (-not $query.WaitForExit(10000)) { $query.Kill(); throw 'Query timed out' }
      if ($query.ExitCode -ne 0) { throw ('Query failed: ' + $errors) }
      return @($output | ConvertFrom-Json)
    } finally { $query.Dispose() }
  }
  $rows = @(Query-Writers)
  if ($rows.Count -ne 1 -or $rows[0].pid -ne $writer.Id -or $rows[0].path -ne $file) { throw 'Open writer was not identified' }
  if ([Math]::Abs(([DateTime]::Parse($rows[0].startedAt).ToUniversalTime() - $writer.StartTime.ToUniversalTime()).TotalMilliseconds) -gt 1) { throw 'Writer start time did not match' }
  $bomRows = @(Query-Writers $true)
  if ($bomRows.Count -ne 1 -or $bomRows[0].pid -ne $writer.Id -or $bomRows[0].path -ne $file) { throw 'UTF-8 BOM input did not identify the same writer' }
  $writer.StandardInput.WriteLine('finish')
  if (-not $writer.WaitForExit(5000)) { throw 'Writer fixture did not finish' }
  if (@(Query-Writers).Count -ne 0) { throw 'Exited writer is still reported' }
  Write-Output 'PASS: Windows runtime writer appears while the file is open and disappears after exit'
} finally {
  if ($null -ne $writer) {
    if (-not $writer.HasExited) { $writer.Kill(); [void]$writer.WaitForExit(5000) }
    $writer.Dispose()
  }
  Remove-Item -LiteralPath $directory -Recurse -Force
  if (Test-Path -LiteralPath $directory) { throw 'Fixture cleanup failed' }
}
