param([switch]$Smoke, [switch]$Offline, [string]$Filter = 'AccessLogBenchmark\.')
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $flags = @('-B','-ntp')
    if ($Offline) { $flags += '-o' }
    & mvn.cmd @flags clean compile org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath `
        '-Dmdep.outputFile=target/bench.cp' '-DincludeScope=runtime'
    if ($LASTEXITCODE -or !(Test-Path 'target/classes/META-INF/BenchmarkList')) { throw 'JMH compilation failed' }
    $cp = "target/classes;$((Get-Content target/bench.cp -Raw).Trim())"
    $java = Join-Path $env:JAVA_HOME 'bin/java.exe'
    $options = @()
    $result = 'target/results.json'
    if ($Smoke) {
        $options = @('-f','1','-wi','0','-i','1','-r','100ms')
        $result = 'target/smoke.json'
    }
    & $java -cp $cp org.openjdk.jmh.Main $Filter -foe true -prof gc -rf json -rff $result @options
    if ($LASTEXITCODE) { throw 'JMH execution failed' }
} finally {
    Pop-Location
}
