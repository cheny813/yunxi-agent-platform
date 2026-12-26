#Requires -Version 5.1
<#
.SYNOPSIS
    以“完全脱离控制台”的方式启动后台进程，并把标准输出/错误写入日志文件。
.DESCRIPTION
    为什么不能直接用 Start-Process，两个独立原因：

    ① 控制台控制事件
    Start-Process 默认经 ShellExecute 启动 cmd.exe，Windows 会为它新建一个**可见的控制台窗口**。
    该窗口一旦被关闭（用户点 X、任务管理器结束宿主、会话注销），系统向窗口内所有进程投递
    CTRL_CLOSE_EVENT；JDK 把该事件映射为 raise(SIGTERM)，后台 JVM 随即进入终止流程，
    若此时连“SIGTERM handler”线程都创建不出来（_beginthreadex 失败），shutdown hook 不执行，
    进程被直接抹掉、端口瞬间释放——表现为“后端莫名消失”。

    ② 句柄继承让启动管道永不 EOF
    CreateProcess 传入 bInheritHandles=true 时，父进程**所有**可继承句柄都会被复制进子进程，
    包括启动终端 stdout 管道的写端。子进程持有该句柄不退出，启动管道就永远等不到 EOF，
    表现为“启动脚本跑完了但管道不返回、终端像卡住”。

    本实现的四条措施：

    · CreateProcess 一律以 bInheritHandles=false 调用：子进程不继承父进程任何句柄，
      父进程的管道写端因此不会泄漏给后台进程，启动管道能正常收到 EOF（实测 2s 退出）。
      官方唯一的句柄白名单机制 PROC_THREAD_ATTRIBUTE_HANDLE_LIST 在本机不可用
      （UpdateProcThreadAttribute 对所有属性类型均返回 ERROR_INVALID_PARAMETER），
      “启动前清除父进程标准句柄的继承标志”也不管用（子进程仍持有管道写端，实测无效）。

    · DETACHED_PROCESS 使子进程不关联任何控制台，收不到任何控制台控制事件；
      CREATE_NEW_PROCESS_GROUP 让它不接收 Ctrl+C。

    · 日志重定向经由一个临时 batch 文件完成。实测：无控制台时，直接由本进程启动的 cmd
      无法把重定向句柄交给外部程序（子进程拿到的标准句柄无效，输出全部丢失）；
      而由 cmd 启动的下一层 cmd 可以正常把句柄传下去。因此 batch 内容写成
      cmd /c ""<程序> <参数> > <日志> 2> <错误日志> < nul"，
      由内层 cmd 负责重定向并把句柄交给目标程序。
      batch 文件用相对名引用并以自身目录为工作目录，避免路径中的空格被 cmd 拆词。

    · batch 内容里的程序路径与参数按 cmd 规则加引号。cmd 会展开 %VAR% 且在双引号外解释
      & | < > ^，因此含这些字符的参数一律直接报错，不做静默猜测——
      错误在启动前暴露，好过运行期拿到一个被篡改的命令行。

    返回的 PID 是承载命令的 cmd.exe 的 PID，不是目标程序自身的 PID。
    cmd 会等待目标程序退出后才退出，二者生命周期基本一致；
    需要定位真实进程时请按端口定位，不要据此 PID 反推命令行。

    环境变量沿用父进程（CreateProcess 的 lpEnvironment 传 NULL），调用方在启动前设置的
    进程级变量（如模型密钥、口令）因此能到达子进程。
.EXAMPLE
    Start-DetachedProcess -FilePath 'java.exe' -ArgumentList '-jar', 'app.jar' -LogPath 'tmp\app.log'
    Start-DetachedProcess -FilePath 'npm' -ArgumentList 'run', 'dev' -WorkingDirectory $webDir -LogPath 'tmp\web.log'
    Start-DetachedProcess -FilePath 'mvn' -ArgumentList '-f', 'pom.xml', 'spring-boot:run' -LogPath 'tmp\out.log' -StdErrPath 'tmp\err.log'
#>
param()

if (-not ('YunxiDetachedLauncher' -as [type])) {
    # C# 部分刻意只含 ASCII：Windows PowerShell 5.1 的 Add-Type 会把源码按系统 ANSI 代码页
    # 交给编译器，非 ASCII 注释可能被改写。说明性文字一律写在 PowerShell 侧。
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
using System.Text;

public static class YunxiDetachedLauncher
{
    private const uint DETACHED_PROCESS = 0x00000008;
    private const uint CREATE_NEW_PROCESS_GROUP = 0x00000200;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct STARTUPINFO
    {
        public int cb;
        public string lpReserved, lpDesktop, lpTitle;
        public int dwX, dwY, dwXSize, dwYSize, dwXCountChars, dwYCountChars;
        public int dwFillAttribute, dwFlags;
        public short wShowWindow, cbReserved2;
        public IntPtr lpReserved2, hStdInput, hStdOutput, hStdError;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PROCESS_INFORMATION
    {
        public IntPtr hProcess, hThread;
        public int dwProcessId, dwThreadId;
    }

    [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CreateProcess(
        string appName, StringBuilder cmdLine, IntPtr procAttr, IntPtr threadAttr,
        bool inheritHandles, uint flags, IntPtr env, string currentDir,
        ref STARTUPINFO si, out PROCESS_INFORMATION pi);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool CloseHandle(IntPtr handle);

    // Runs cmd.exe detached from any console. commandText is the /C command; it is
    // wrapped in one pair of quotes so that cmd strips exactly that pair and the
    // command body survives verbatim. The child inherits no handle from this
    // process, so the caller's stdout pipe write end never leaks into the
    // background process and the launching shell always sees EOF.
    // Returns the pid of the cmd.exe that carries the command.
    public static int Spawn(string cmdExePath, string commandText, string workingDirectory)
    {
        if (string.IsNullOrEmpty(cmdExePath))
        {
            throw new ArgumentException("cmdExePath must not be empty");
        }
        if (string.IsNullOrEmpty(commandText))
        {
            throw new ArgumentException("commandText must not be empty");
        }

        StringBuilder cmdLine = new StringBuilder();
        cmdLine.Append('"').Append(cmdExePath).Append('"');
        cmdLine.Append(" /S /C \"");
        cmdLine.Append(commandText);
        cmdLine.Append('"');

        STARTUPINFO si = new STARTUPINFO();
        si.cb = Marshal.SizeOf(si);

        PROCESS_INFORMATION pi;
        bool ok;
        int err;
        try
        {
            ok = CreateProcess(cmdExePath, cmdLine, IntPtr.Zero, IntPtr.Zero, false,
                DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP, IntPtr.Zero,
                string.IsNullOrEmpty(workingDirectory) ? null : workingDirectory, ref si, out pi);
            err = Marshal.GetLastWin32Error();
        }
        catch (Exception ex)
        {
            throw new InvalidOperationException("CreateProcess failed for " + cmdExePath, ex);
        }
        if (!ok)
        {
            throw new InvalidOperationException("CreateProcess failed for " + cmdExePath + ", Win32 error " + err);
        }
        CloseHandle(pi.hThread);
        CloseHandle(pi.hProcess);
        return pi.dwProcessId;
    }
}
'@
}

function ConvertTo-CmdArgument {
    <#
    .SYNOPSIS
        把一个参数转换为 cmd.exe 命令行里安全的写法。
    .DESCRIPTION
        cmd.exe 会展开 %VAR%（双引号内也照展开），并把 & | < > ^ 当作命令分隔符；
        双引号本身又会破坏引号配对。因此含这些字符的参数一律直接报错，
        不做静默猜测——错误在启动前暴露，好过运行期拿到一个被篡改的命令行。
    #>
    param(
        [Parameter(Mandatory = $true)]
        [AllowEmptyString()]
        [string]$Value
    )

    if ($Value -match '[%"\r\n]') {
        throw "参数含 cmd.exe 无法安全承载的字符（% 、双引号或换行）: $Value"
    }
    if ($Value -match '[\s&|<>()^]') {
        # cmd 侧不解释双引号内的反斜杠，但目标程序按 CommandLineToArgvW 规则解析，
        # 末尾反斜杠会被当成转义，故尾部的反斜杠需要成对给出。
        $escaped = [regex]::Replace($Value, '(\\+)$', '$1$1')
        return '"' + $escaped + '"'
    }
    return $Value
}

function Start-DetachedProcess {
    <#
    .SYNOPSIS
        启动一个不挂控制台的后台进程，输出写入日志文件。
    .PARAMETER FilePath
        被拉起的可执行文件或脚本（如 'java.exe'、'npm'、'mvn'）；经 PATH 解析成绝对路径。
        .cmd / .bat 由 cmd.exe 直接承载，无需额外处理。
    .PARAMETER ArgumentList
        参数数组，逐个按 cmd.exe 规则加引号。
    .PARAMETER WorkingDirectory
        子进程工作目录；默认当前目录。
    .PARAMETER LogPath
        标准输出的落盘路径（每次启动覆盖）。
    .PARAMETER StdErrPath
        标准错误的落盘路径；为空时与标准输出合并到同一文件。
    .OUTPUTS
        承载命令的 cmd.exe 的 PID（int）。
    #>
    param(
        [Parameter(Mandatory = $true)]
        [string]$FilePath,
        [string[]]$ArgumentList = @(),
        [string]$WorkingDirectory = '',
        [Parameter(Mandatory = $true)]
        [string]$LogPath,
        [string]$StdErrPath = ''
    )

    if (-not $WorkingDirectory) {
        $WorkingDirectory = (Get-Location).Path
    }
    if (-not (Test-Path -LiteralPath $WorkingDirectory -PathType Container)) {
        throw "工作目录不存在: $WorkingDirectory"
    }
    foreach ($p in @($LogPath, $StdErrPath)) {
        if (-not $p) { continue }
        $logDir = Split-Path -Parent $p
        if ($logDir -and -not (Test-Path -LiteralPath $logDir)) {
            New-Item -ItemType Directory -Force -Path $logDir | Out-Null
        }
    }

    # 解析成绝对路径：CreateProcess 指定 lpApplicationName 时不做 PATH 搜索，
    # 解析不到即视为配置错误，直接失败而非静默换用别的可执行文件。
    $exePath = $null
    if (Test-Path -LiteralPath $FilePath -PathType Leaf) {
        $exePath = (Resolve-Path -LiteralPath $FilePath).Path
    } else {
        $cmd = Get-Command -Name $FilePath -CommandType Application -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if (-not $cmd) { throw "找不到可执行文件: $FilePath" }
        $exePath = $cmd.Source
    }

    $parts = @((ConvertTo-CmdArgument $exePath))
    foreach ($arg in $ArgumentList) {
        if ($null -eq $arg) { continue }
        $parts += (ConvertTo-CmdArgument ([string]$arg))
    }
    $programCmdLine = $parts -join ' '

    # 重定向交给内层 cmd：它 spawn 的子进程与它共用同一组标准句柄，输出因此落盘。
    # stdin 接 nul，让目标程序读到 EOF 而不是挂在无效句柄上。
    # 重定向算子放在程序命令之前：cmd 解析命令词时，若命令词以引号开头，
    # 可执行路径取“首个引号与末个引号之间”的文本；把重定向放在前面，
    # 程序路径的引号对就成了整条命令行里最后一对，路径才能被完整还原。
    $redirect = '> ' + (ConvertTo-CmdArgument $LogPath)
    if ($StdErrPath) {
        $redirect += ' 2> ' + (ConvertTo-CmdArgument $StdErrPath)
    } else {
        $redirect += ' 2>&1'
    }
    $redirect += ' < nul '

    # 临时 batch：程序路径与参数都在 batch 里按 cmd 规则加引号；
    # batch 用相对名引用（以自身目录为工作目录），避免路径里的空格被 cmd 拆词。
    $batchDir = Split-Path -Parent $LogPath
    if (-not $batchDir) { $batchDir = (Get-Location).Path }
    $batchName = 'yunxi-launch-' + [guid]::NewGuid().ToString('N') + '.cmd'
    $batchPath = Join-Path $batchDir $batchName

    $batchLines = @(
        '@echo off',
        ('cd /d ' + (ConvertTo-CmdArgument $WorkingDirectory)),
        ('cmd /c "' + $redirect + $programCmdLine + '"'),
        'del "%~f0"'
    )
    Set-Content -LiteralPath $batchPath -Value $batchLines -Encoding ASCII

    $cmdExe = (Get-Command -Name 'cmd.exe' -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1).Source
    if (-not $cmdExe) { throw "找不到 cmd.exe" }

    try {
        return [YunxiDetachedLauncher]::Spawn($cmdExe, $batchName, $batchDir)
    } catch {
        if (Test-Path -LiteralPath $batchPath) {
            Remove-Item -LiteralPath $batchPath -Force -ErrorAction SilentlyContinue
        }
        throw
    }
}
