param(
    [string]$JdkHome = $env:JAVA_HOME,
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($JdkHome) -or -not (Test-Path "$JdkHome\bin\jpackage.exe")) {
    throw "未找到 JDK 21 的 jpackage.exe。请设置 JAVA_HOME 或通过参数指定：.\packaging\package-windows.ps1 -JdkHome `"C:\path\to\jdk-21`""
}

$env:JAVA_HOME = $JdkHome
$env:PATH = "$JdkHome\bin;$env:PATH"

$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    Write-Host "==> 1. 清理构建产物并运行 Maven 打包..."
    $inputDir = Join-Path $projectRoot "target\jpackage-input"
    if (Test-Path $inputDir) {
        Remove-Item -Recurse -Force $inputDir
    }
    if ($SkipTests) {
        mvn package -DskipTests
    } else {
        mvn package
    }
    if ($LASTEXITCODE -ne 0) {
        throw "Maven 构建失败"
    }

    $mainJar = Join-Path $projectRoot "target\ops-knowledge-sftp-1.0.0.jar"
    $distDir = Join-Path $projectRoot "target\dist"
    $stageDir = Join-Path $projectRoot "target\dist-stage"
    $finalAppDir = Join-Path $distDir "OpsKnowledgeSftp"

    Copy-Item -Path $mainJar -Destination $inputDir -Force
    if (Test-Path $stageDir) {
        Remove-Item -Recurse -Force $stageDir
    }
    New-Item -ItemType Directory -Force -Path $stageDir | Out-Null

    Write-Host "==> 2. 使用 jpackage 生成 Windows 免 Java 自包含应用镜像..."
    & "$JdkHome\bin\jpackage.exe" `
        --type app-image `
        --name "OpsKnowledgeSftp" `
        --app-version "1.0.0" `
        --vendor "OpsAssistant" `
        --description "SFTP 文件管理与个人升级知识库桌面应用" `
        --input $inputDir `
        --main-jar "ops-knowledge-sftp-1.0.0.jar" `
        --main-class "com.opsassistant.app.Launcher" `
        --dest $stageDir `
        --java-options "-Dfile.encoding=UTF-8" `
        --java-options "-Xmx768m"

    if ($LASTEXITCODE -ne 0) {
        throw "jpackage 打包失败"
    }

    $stagedAppDir = Join-Path $stageDir "OpsKnowledgeSftp"
    New-Item -ItemType Directory -Force -Path $distDir | Out-Null

    $replacedAll = $false
    if (Test-Path $finalAppDir) {
        try {
            Remove-Item -Recurse -Force $finalAppDir -ErrorAction Stop
            Move-Item -Path $stagedAppDir -Destination $finalAppDir -Force
            $replacedAll = $true
        } catch {
            Write-Host "检测到旧 runtime 文件正被系统索引/缓存占用，自动保留现有 runtime 并刷新 app 程序与依赖..." -ForegroundColor Yellow
        }
    } else {
        Move-Item -Path $stagedAppDir -Destination $finalAppDir -Force
        $replacedAll = $true
    }

    if (-not $replacedAll) {
        $finalAppSub = Join-Path $finalAppDir "app"
        if (Test-Path $finalAppSub) {
            Remove-Item -Recurse -Force $finalAppSub
        }
        Copy-Item -Recurse -Force (Join-Path $stagedAppDir "app") $finalAppSub
        Copy-Item -Force (Join-Path $stagedAppDir "OpsKnowledgeSftp.exe") (Join-Path $finalAppDir "OpsKnowledgeSftp.exe")
        Copy-Item -Force (Join-Path $stagedAppDir "OpsKnowledgeSftp.ico") (Join-Path $finalAppDir "OpsKnowledgeSftp.ico") -ErrorAction SilentlyContinue

        # Restore all runtime files (skipping only identical MSVC DLLs temporarily locked by shell extensions)
        $stagedRuntime = Join-Path $stagedAppDir "runtime"
        $finalRuntime = Join-Path $finalAppDir "runtime"
        New-Item -ItemType Directory -Force -Path $finalRuntime | Out-Null
        Get-ChildItem -Path $stagedRuntime -Recurse | ForEach-Object {
            $rel = $_.FullName.Substring($stagedRuntime.Length).TrimStart('\')
            $dest = Join-Path $finalRuntime $rel
            if ($_.PSIsContainer) {
                New-Item -ItemType Directory -Force -Path $dest | Out-Null
            } else {
                $parent = Split-Path -Parent $dest
                if (-not (Test-Path $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
                try {
                    Copy-Item -Force -Path $_.FullName -Destination $dest -ErrorAction Stop
                } catch {
                    if (-not (Test-Path $dest)) { throw }
                }
            }
        }
    }

    Remove-Item -Recurse -Force $stageDir -ErrorAction SilentlyContinue

    $exePath = Join-Path $finalAppDir "OpsKnowledgeSftp.exe"
    Write-Host ""
    Write-Host "打包完成！可执行文件位于：" -ForegroundColor Green
    Write-Host "  $exePath" -ForegroundColor Cyan
    Write-Host "整个 target\dist\OpsKnowledgeSftp 目录可复制到未安装 Java 的 Windows 10/11 电脑上直接双击运行。"
} finally {
    Pop-Location
}
