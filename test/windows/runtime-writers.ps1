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
  # Exercise the same Node -> PowerShell byte pipe as the shipped connector.
  # Do not mix StreamWriter with direct BaseStream writes in the fixture.
  $queryTest = Join-Path $PSScriptRoot 'query-runtime-writers.mjs'
  & node $queryTest $file $writer.Id $writer.StartTime.ToUniversalTime().ToString('o')
  if ($LASTEXITCODE -ne 0) { throw 'Open writer query failed' }
  $writer.StandardInput.WriteLine('finish')
  if (-not $writer.WaitForExit(5000)) { throw 'Writer fixture did not finish' }
  & node $queryTest $file 0
  if ($LASTEXITCODE -ne 0) { throw 'Exited writer is still reported' }
  Write-Output 'PASS: Windows runtime writer appears while the file is open and disappears after exit'
} finally {
  if ($null -ne $writer) {
    if (-not $writer.HasExited) { $writer.Kill(); [void]$writer.WaitForExit(5000) }
    $writer.Dispose()
  }
  Remove-Item -LiteralPath $directory -Recurse -Force
  if (Test-Path -LiteralPath $directory) { throw 'Fixture cleanup failed' }
}
