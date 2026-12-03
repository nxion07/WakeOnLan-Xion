using System.Diagnostics;
using Microsoft.Win32;

namespace WakeUpOnLanXion.Companion;

internal static class Program
{
    private const string AppName = "WakeUpOnLan-xion";
    private const string MutexName = @"Global\WakeUpOnLan-xion-PC";

    [STAThread]
    private static void Main()
    {
        using var mutex = new Mutex(initiallyOwned: true, MutexName, out var createdNew);
        if (!createdNew)
        {
            return;
        }

        ApplicationConfiguration.Initialize();
        AppLogger.Initialize();
        AppLogger.Info("WakeUpOnLan-xion PC Companion starting...");

        using var context = new TrayApplicationContext();
        Application.Run(context);
    }
}

internal static class AppLogger
{
    private static readonly object Sync = new();
    public static string LogFilePath { get; private set; } = string.Empty;

    public static void Initialize()
    {
        var dir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "WakeUpOnLan-xion"
        );
        Directory.CreateDirectory(dir);
        LogFilePath = Path.Combine(dir, "companion.log");
    }

    public static void Info(string message) => Write("INF", message);
    public static void Error(string message) => Write("ERR", message);

    private static void Write(string level, string message)
    {
        if (string.IsNullOrEmpty(LogFilePath)) return;
        var line = $"{DateTimeOffset.Now:yyyy-MM-dd HH:mm:ss.fff} [{level}] {message}{Environment.NewLine}";
        lock (Sync)
        {
            File.AppendAllText(LogFilePath, line);
        }
    }
}

internal sealed class TrayApplicationContext : ApplicationContext
{
    private const string RunKeyPath = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValueName = "WakeUpOnLan-xion";

    private readonly NotifyIcon _trayIcon;
    private readonly CompanionServer _server = new();
    private readonly ToolStripMenuItem _startupItem;

    public TrayApplicationContext()
    {
        _startupItem = new ToolStripMenuItem("Run at Windows startup")
        {
            Checked = IsStartupEnabled(),
            CheckOnClick = true
        };
        _startupItem.Click += (_, _) => SetStartupEnabled(_startupItem.Checked);

        var menu = new ContextMenuStrip();
        menu.Items.Add("Show PC Info", null, (_, _) => ShowPcInfo());
        menu.Items.Add(_startupItem);
        menu.Items.Add("Check for Updates", null, (_, _) => _ = UpdateService.CheckForUpdatesAsync(manual: true, _trayIcon));
        menu.Items.Add("Open Log File", null, (_, _) => OpenLogFile());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Quit", null, (_, _) => ExitThread());

        _trayIcon = new NotifyIcon
        {
            Icon = SystemIcons.Application,
            Text = $"WakeUpOnLan-xion v{UpdateService.CurrentVersionString} (Port 20388)",
            Visible = true,
            ContextMenuStrip = menu
        };
        _trayIcon.DoubleClick += (_, _) => ShowPcInfo();

        try
        {
            _server.Start();
            _ = Task.Run(() => UpdateService.CheckForUpdatesAsync(manual: false, _trayIcon));
        }
        catch (Exception ex)
        {
            AppLogger.Error($"Failed to start server: {ex.Message}");
            _trayIcon.ShowBalloonTip(
                5000,
                "WakeUpOnLan-xion Error",
                $"Could not bind port {CompanionServer.Port}: {ex.Message}",
                ToolTipIcon.Error
            );
        }
    }

    private void ShowPcInfo()
    {
        var meta = NetworkInfo.GetPrimaryMetadata();
        var body = meta is null
            ? "No active IPv4 network adapter detected."
            : $"Device: {meta.DeviceName}\nIP: {meta.IpAddress}\nMAC: {meta.MacAddress}\nPort: {CompanionServer.Port} (TCP/UDP)";

        MessageBox.Show(body, "WakeUpOnLan-xion PC Info", MessageBoxButtons.OK, MessageBoxIcon.Information);
    }

    private static void OpenLogFile()
    {
        if (File.Exists(AppLogger.LogFilePath))
        {
            Process.Start(new ProcessStartInfo(AppLogger.LogFilePath) { UseShellExecute = true });
        }
    }

    private static bool IsStartupEnabled()
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKeyPath, writable: false);
        return key?.GetValue(RunValueName) is string;
    }

    private static void SetStartupEnabled(bool enable)
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKeyPath, writable: true);
        if (key is null) return;

        if (enable)
        {
            var exePath = Environment.ProcessPath;
            if (!string.IsNullOrEmpty(exePath))
            {
                key.SetValue(RunValueName, $"\"{exePath}\"");
            }
        }
        else
        {
            key.DeleteValue(RunValueName, throwOnMissingValue: false);
        }
    }

    protected override void ExitThreadCore()
    {
        AppLogger.Info("Exiting WakeUpOnLan-xion PC Companion.");
        _server.Dispose();
        _trayIcon.Visible = false;
        _trayIcon.Dispose();
        base.ExitThreadCore();
    }
}
