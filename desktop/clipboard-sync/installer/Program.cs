// SPDX-License-Identifier: LGPL-2.1-or-later
//
// 「忧郁的企鹅之声」安装/卸载器。
// 目标：让便携构建进得了「设置 → 应用 → 已安装的应用」，并且卸载时把装过的东西清干净。
// 只写 HKCU（不需要管理员），不装服务、不写系统目录。

using System.Diagnostics;
using System.Reflection;
using System.Windows.Forms;
using Microsoft.Win32;

namespace PenguinSetup;

internal static class Program
{
    private const string DisplayName = "忧郁的企鹅之声";
    private const string Publisher = "企鹅互联";
    private const string AppExeName = "忧郁的企鹅之声.exe";
    private const string SetupExeName = "卸载-忧郁的企鹅之声.exe";
    private const string Version = "0.68.0";

    [STAThread]
    private static int Main(string[] args)
    {
        try
        {
            if (args.Length == 0)
            {
                // 双击：装完弹一个对话框说明结果。控制台版双击只会闪一下黑框，用户以为没装成。
                int code = Install();
                Say(code == 0
                    ? $"已安装到：{InstallDir}\n\n托盘图标在右下角，双击可打开窗口。可在这里卸载：{Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData)}\\忧郁的企鹅之声"
                    : "安装失败，请右键以管理员身份运行，或查看 %LOCALAPPDATA% 目录权限。");
                return code;
            }
            return args.FirstOrDefault() switch
            {
                "--install" => Install(),
                "--uninstall" => Uninstall(),
                "--self-check" => SelfCheck(),
                _ => Usage()
            };
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"FAIL {ex.GetType().Name}: {ex.Message}");
            return 1;
        }
    }

    /// <summary>没有控制台（WinExe）时用消息框反馈；命令行调用的 --self-check 仍走 stdout。</summary>
    private static void Say(string message) =>
        MessageBox.Show(message, "忧郁的企鹅之声", MessageBoxButtons.OK, MessageBoxIcon.Information);

    private static string InstallDir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), DisplayName);

    private static string UninstallKey => $@"Software\Microsoft\Windows\CurrentVersion\Uninstall\{DisplayName}";

    private static int Install()
    {
        var payload = Assembly.GetExecutingAssembly().GetManifestResourceStream("PenguinClipboardSync.exe")
                      ?? throw new InvalidOperationException("内置主程序缺失，安装包损坏");
        Directory.CreateDirectory(InstallDir);
        var appPath = Path.Combine(InstallDir, AppExeName);
        using (var file = File.Create(appPath)) payload.CopyTo(file);

        // 卸载器自己也要留在安装目录：UninstallString 必须能在安装包被删除后继续工作。
        var setupPath = Path.Combine(InstallDir, SetupExeName);
        var self = Environment.ProcessPath;
        if (self != null && !string.Equals(self, setupPath, StringComparison.OrdinalIgnoreCase))
        {
            try { File.Copy(self, setupPath, overwrite: true); }
            catch (IOException) { /* 已经在运行同一个文件 */ }
        }

        var sizeKb = (int)(new FileInfo(appPath).Length / 1024);
        using (var key = Registry.CurrentUser.CreateSubKey(UninstallKey))
        {
            key.SetValue("DisplayName", DisplayName, RegistryValueKind.String);
            key.SetValue("DisplayVersion", Version, RegistryValueKind.String);
            key.SetValue("Publisher", Publisher, RegistryValueKind.String);
            key.SetValue("DisplayIcon", appPath, RegistryValueKind.String);
            key.SetValue("InstallLocation", InstallDir, RegistryValueKind.String);
            key.SetValue("EstimatedSize", sizeKb, RegistryValueKind.DWord);
            key.SetValue("NoModify", 1, RegistryValueKind.DWord);
            key.SetValue("NoRepair", 1, RegistryValueKind.DWord);
            key.SetValue("UninstallString", $"\"{setupPath}\" --uninstall", RegistryValueKind.String);
            key.SetValue("QuietUninstallString", $"\"{setupPath}\" --uninstall --quiet", RegistryValueKind.String);
        }

        TryCreateShortcut(Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.StartMenu), "Programs",
            $"{DisplayName}.lnk"), appPath);

        Console.WriteLine($"已安装到 {InstallDir}");
        Console.WriteLine($"运行：{appPath}");
        if (Environment.GetCommandLineArgs().Contains("--quiet")) return 0;
        Process.Start(new ProcessStartInfo(appPath) { UseShellExecute = true });
        return 0;
    }

    private static int Uninstall()
    {
        try
        {
            var shortcut = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.StartMenu), "Programs", $"{DisplayName}.lnk");
            if (File.Exists(shortcut)) File.Delete(shortcut);
            Registry.CurrentUser.DeleteSubKeyTree(UninstallKey, throwOnMissingSubKey: false);
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"清理注册表/快捷方式失败：{ex.Message}");
        }

        // 删除自身所在目录要在进程退出后做，否则文件被占用。
        var dir = InstallDir;
        if (Directory.Exists(dir))
        {
            var script = Path.Combine(Path.GetTempPath(), $"penguin-uninstall-{Guid.NewGuid():N}.cmd");
            File.WriteAllText(script,
                "@echo off\r\n" +
                "ping 127.0.0.1 -n 3 >nul\r\n" +
                $"rmdir /s /q \"{dir}\"\r\n" +
                $"del /q \"%~f0\"\r\n");
            Process.Start(new ProcessStartInfo("cmd.exe", $"/c \"{script}\"") { CreateNoWindow = true, UseShellExecute = false });
        }

        Console.WriteLine("已卸载");
        return 0;
    }

    private static int SelfCheck()
    {
        var ok = true;
        void Check(string name, bool passed)
        {
            Console.WriteLine($"{(passed ? "PASS" : "FAIL")} {name}");
            ok &= passed;
        }

        var payload = Assembly.GetExecutingAssembly().GetManifestResourceStream("PenguinClipboardSync.exe");
        Check("安装包内置主程序", payload is { Length: > 1_000_000 });
        Check("安装目录位于用户目录", InstallDir.Contains("AppData", StringComparison.OrdinalIgnoreCase));
        Check("卸载键名与显示名一致", UninstallKey.EndsWith(DisplayName, StringComparison.Ordinal));
        Check("显示名与手机端一致", DisplayName == "忧郁的企鹅之声");
        Console.WriteLine(ok ? "SELF-CHECK OK" : "SELF-CHECK FAILED");
        return ok ? 0 : 1;
    }

    private static int Usage()
    {
        Console.WriteLine("用法：忧郁的企鹅之声-安装程序.exe [--install | --uninstall | --self-check]");
        return 0;
    }

    private static void TryCreateShortcut(string linkPath, string targetPath)
    {
        try
        {
            var dir = Path.GetDirectoryName(linkPath);
            if (dir != null) Directory.CreateDirectory(dir);
            var shellType = Type.GetTypeFromProgID("WScript.Shell");
            if (shellType == null) return;
            dynamic shell = Activator.CreateInstance(shellType)!;
            dynamic shortcut = shell.CreateShortcut(linkPath);
            shortcut.TargetPath = targetPath;
            shortcut.WorkingDirectory = Path.GetDirectoryName(targetPath);
            shortcut.IconLocation = targetPath;
            shortcut.Description = DisplayName;
            shortcut.Save();
        }
        catch (Exception ex)
        {
            // 快捷方式只是便利项，失败不阻断安装。
            Console.Error.WriteLine($"创建开始菜单快捷方式失败：{ex.Message}");
        }
    }
}
