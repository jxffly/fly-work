# Local development only. Never echo credentials or persist supplied environment variables.
$ErrorActionPreference = 'Stop'
if ($env:ADMIN_TOKEN -and $env:ORDER_TOKEN) { return }
$directory = Join-Path $HOME '.areon-order-engine'
$file = Join-Path $directory 'tokens.properties'
if (!(Test-Path -LiteralPath $file)) {
    [void][IO.Directory]::CreateDirectory($directory)
    if ((Get-Item -LiteralPath $directory -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw 'Expected a local directory for development credentials'
    }
    $acl = Get-Acl -LiteralPath $directory
    $acl.SetAccessRuleProtection($true, $false)
    $user = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl.SetAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        $user, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'))
    Set-Acl -LiteralPath $directory -AclObject $acl
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $lines = foreach ($key in 'ADMIN_TOKEN','ORDER_TOKEN') {
            $bytes = [byte[]]::new(32)
            $rng.GetBytes($bytes)
            "$key=$([BitConverter]::ToString($bytes).Replace('-',''))"
        }
        $stream = [IO.File]::Open($file, 'CreateNew', 'Write', 'None')
        try {
            $data = [Text.Encoding]::ASCII.GetBytes(($lines -join "`n"))
            $stream.Write($data, 0, $data.Length)
        } finally { $stream.Dispose() }
    } finally { $rng.Dispose() }
}
$tokens = ConvertFrom-StringData -StringData (Get-Content -LiteralPath $file -Raw)
if (!$env:ADMIN_TOKEN) { $env:ADMIN_TOKEN = $tokens.ADMIN_TOKEN }
if (!$env:ORDER_TOKEN) { $env:ORDER_TOKEN = $tokens.ORDER_TOKEN }
