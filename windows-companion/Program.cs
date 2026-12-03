using System.Diagnostics;
using System.Drawing;
using Microsoft.Win32;

namespace WakeUpOnLanXion.Companion;

internal static class Program
{
    private const string MutexName = @"Global\WakeUpOnLan-xion-PC";
    private const string ShowEventName = @"Global\WakeUpOnLan-xion-ShowWindow";

    [STAThread]
    private static void Main(string[] args)
    {
        using var mutex = new Mutex(initiallyOwned: true, MutexName, out var createdNew);
        if (!createdNew)
        {
            if (EventWaitHandle.TryOpenExisting(ShowEventName, out var showEvent))
            {
                showEvent.Set();
                showEvent.Dispose();
            }
            return;
        }

        ApplicationConfiguration.Initialize();
        AppLogger.Initialize();
        AppLogger.Info("WakeUpOnLan-xion PC Companion starting...");

        var startMinimized = args.Any(a => a.Equals("--minimized", StringComparison.OrdinalIgnoreCase));
        using var context = new TrayApplicationContext(startMinimized, ShowEventName);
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

internal sealed class StatusForm : Form
{
    private readonly Label _statusLabel;
    private readonly Label _deviceLabel;
    private readonly Label _ipLabel;
    private readonly Label _macLabel;
    private readonly Label _firewallLabel;
    private readonly CheckBox _startupCheck;
    private readonly Button _firewallButton;

    public StatusForm(
        bool isStartupEnabled,
        Action<bool> onToggleStartup,
        Action onCheckUpdates,
        Action onOpenLogs,
        Action onQuit)
    {
        Text = $"WakeUpOnLan-xion v{UpdateService.CurrentVersionString}";
        Icon = TrayApplicationContext.LoadAppIcon();
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(420, 345);
        BackColor = Color.FromArgb(10, 10, 12);
        ForeColor = Color.White;
        Font = new Font("Segoe UI", 9.5f);

        var title = new Label
        {
            Text = "WakeUpOnLan-xion PC Companion",
            Font = new Font("Segoe UI", 13f, FontStyle.Bold),
            ForeColor = Color.White,
            Location = new Point(20, 18),
            AutoSize = true
        };

        _statusLabel = new Label
        {
            Text = $"Listening on TCP/UDP Port {CompanionServer.Port}",
            ForeColor = Color.FromArgb(80, 220, 130),
            Location = new Point(20, 48),
            AutoSize = true
        };

        var infoPanel = new Panel
        {
            Location = new Point(20, 82),
            Size = new Size(380, 112),
            BackColor = Color.FromArgb(20, 20, 24)
        };

        _deviceLabel = CreateInfoLabel(infoPanel, 14);
        _ipLabel = CreateInfoLabel(infoPanel, 38);
        _macLabel = CreateInfoLabel(infoPanel, 62);
        _firewallLabel = CreateInfoLabel(infoPanel, 86);

        _startupCheck = new CheckBox
        {
            Text = "Run at Windows startup",
            Checked = isStartupEnabled,
            Location = new Point(20, 208),
            AutoSize = true,
            ForeColor = Color.White
        };
        _startupCheck.CheckedChanged += (_, _) => onToggleStartup(_startupCheck.Checked);

        var unlockSetupButton = CreateButton("Fingerprint Unlock Setup", new Point(200, 204), new Size(200, 30), Color.FromArgb(24, 48, 72), Color.White);
        unlockSetupButton.Click += (_, _) =>
        {
            using var dlg = new UnlockSetupForm();
            dlg.ShowDialog(this);
            RefreshInfo();
        };

        _firewallButton = CreateButton("Allow Port 20388 in Firewall", new Point(20, 242), new Size(210, 34), Color.White, Color.Black);
        _firewallButton.Click += (_, _) =>
        {
            TrayApplicationContext.EnsureFirewallRulesInteractive();
            RefreshInfo();
        };

        var updateButton = CreateButton("Check Updates", new Point(240, 242), new Size(160, 34), Color.FromArgb(30, 30, 34), Color.White);
        updateButton.Click += (_, _) => onCheckUpdates();

        var logsButton = CreateButton("Open Logs", new Point(20, 288), new Size(120, 34), Color.FromArgb(30, 30, 34), Color.White);
        logsButton.Click += (_, _) => onOpenLogs();

        var hideButton = CreateButton("Hide to Tray", new Point(150, 288), new Size(130, 34), Color.FromArgb(30, 30, 34), Color.White);
        hideButton.Click += (_, _) => Hide();

        var quitButton = CreateButton("Quit", new Point(290, 288), new Size(110, 34), Color.FromArgb(70, 24, 24), Color.White);
        quitButton.Click += (_, _) => onQuit();

        Controls.AddRange(
        [
            title, _statusLabel, infoPanel, _startupCheck, unlockSetupButton,
            _firewallButton, updateButton, logsButton, hideButton, quitButton
        ]);

        FormClosing += (_, e) =>
        {
            if (e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true;
                Hide();
            }
        };

        RefreshInfo();
    }

    public void RefreshInfo()
    {
        var meta = NetworkInfo.GetPrimaryMetadata();
        if (meta is null)
        {
            _deviceLabel.Text = "Device:   No active IPv4 adapter";
            _ipLabel.Text = "IP:       --";
            _macLabel.Text = "MAC:      --";
        }
        else
        {
            _deviceLabel.Text = $"Device:   {meta.DeviceName}";
            _ipLabel.Text = $"IP:       {meta.IpAddress}";
            _macLabel.Text = $"MAC:      {meta.MacAddress}";
        }

        var fwOk = TrayApplicationContext.HasFirewallRule();
        _firewallLabel.Text = fwOk ? "Firewall: Allowed (Port 20388)" : "Firewall: Not configured (click Allow below)";
        _firewallLabel.ForeColor = fwOk ? Color.FromArgb(80, 220, 130) : Color.FromArgb(255, 180, 70);
    }

    private static Label CreateInfoLabel(Panel parent, int top)
    {
        var lbl = new Label
        {
            Location = new Point(14, top),
            AutoSize = true,
            Font = new Font("Consolas", 9.5f),
            ForeColor = Color.Gainsboro
        };
        parent.Controls.Add(lbl);
        return lbl;
    }

    private static Button CreateButton(string text, Point location, Size size, Color back, Color fore) =>
        new()
        {
            Text = text,
            Location = location,
            Size = size,
            FlatStyle = FlatStyle.Flat,
            BackColor = back,
            ForeColor = fore,
            FlatAppearance = { BorderColor = Color.FromArgb(50, 50, 56), BorderSize = 1 }
        };
}

internal sealed class TrayApplicationContext : ApplicationContext
{
    private const string RunKeyPath = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValueName = "WakeUpOnLan-xion";
    private const string TcpRuleName = "WakeUpOnLan-xion (TCP 20388)";
    private const string UdpRuleName = "WakeUpOnLan-xion (UDP 20388)";

    private readonly NotifyIcon _trayIcon;
    private readonly CompanionServer _server = new();
    private readonly StatusForm _statusForm;
    private readonly EventWaitHandle _showEvent;
    private readonly RegisteredWaitHandle _showWaitHandle;

    public TrayApplicationContext(bool startMinimized, string showEventName)
    {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Open WakeUpOnLan-xion", null, (_, _) => ShowStatusWindow());
        menu.Items.Add("Allow Firewall (Port 20388)", null, (_, _) =>
        {
            EnsureFirewallRulesInteractive();
            _statusForm?.RefreshInfo();
        });
        menu.Items.Add("Check for Updates", null, (_, _) => _ = UpdateService.CheckForUpdatesAsync(manual: true, _trayIcon));
        menu.Items.Add("Open Log File", null, (_, _) => OpenLogFile());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Quit", null, (_, _) => ExitThread());

        _trayIcon = new NotifyIcon
        {
            Icon = LoadAppIcon(),
            Text = $"WakeUpOnLan-xion v{UpdateService.CurrentVersionString} (Port 20388)",
            Visible = true,
            ContextMenuStrip = menu
        };
        _trayIcon.DoubleClick += (_, _) => ShowStatusWindow();

        _statusForm = new StatusForm(
            isStartupEnabled: IsStartupEnabled(),
            onToggleStartup: SetStartupEnabled,
            onCheckUpdates: () => _ = UpdateService.CheckForUpdatesAsync(manual: true, _trayIcon),
            onOpenLogs: OpenLogFile,
            onQuit: ExitThread
        );

        _showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, showEventName);
        _showWaitHandle = ThreadPool.RegisterWaitForSingleObject(
            _showEvent,
            (_, _) => _statusForm.BeginInvoke(ShowStatusWindow),
            null,
            Timeout.Infinite,
            executeOnlyOnce: false
        );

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

        if (!startMinimized)
        {
            ShowStatusWindow();
        }
    }

    public static Icon LoadAppIcon()
    {
        try
        {
            var asm = typeof(Program).Assembly;
            var resName = asm.GetManifestResourceNames().FirstOrDefault(n => n.EndsWith("app.ico", StringComparison.OrdinalIgnoreCase));
            if (resName is not null)
            {
                using var stream = asm.GetManifestResourceStream(resName);
                if (stream is not null) return new Icon(stream);
            }
        }
        catch { }
        return SystemIcons.Application;
    }

    private void ShowStatusWindow()
    {
        _statusForm.RefreshInfo();
        if (!_statusForm.Visible)
        {
            _statusForm.Show();
        }
        if (_statusForm.WindowState == FormWindowState.Minimized)
        {
            _statusForm.WindowState = FormWindowState.Normal;
        }
        _statusForm.Activate();
    }

    public static bool HasFirewallRule()
    {
        try
        {
            var psi = new ProcessStartInfo("netsh", $"advfirewall firewall show rule name=\"{TcpRuleName}\"")
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            using var p = Process.Start(psi);
            p?.WaitForExit(3000);
            return p?.ExitCode == 0;
        }
        catch
        {
            return false;
        }
    }

    public static void EnsureFirewallRulesInteractive()
    {
        try
        {
            var cmd =
                $"netsh advfirewall firewall delete rule name=\"{TcpRuleName}\" >nul 2>&1 & " +
                $"netsh advfirewall firewall delete rule name=\"{UdpRuleName}\" >nul 2>&1 & " +
                $"netsh advfirewall firewall add rule name=\"{TcpRuleName}\" dir=in action=allow protocol=TCP localport={CompanionServer.Port} profile=any & " +
                $"netsh advfirewall firewall add rule name=\"{UdpRuleName}\" dir=in action=allow protocol=UDP localport={CompanionServer.Port} profile=any";

            var proc = Process.Start(new ProcessStartInfo("cmd.exe", $"/c {cmd}")
            {
                Verb = "runas",
                UseShellExecute = true,
                WindowStyle = ProcessWindowStyle.Hidden
            });
            proc?.WaitForExit(10000);
            AppLogger.Info("Updated Windows Firewall rules for TCP/UDP port 20388.");
        }
        catch (Exception ex)
        {
            AppLogger.Error($"Firewall rule update cancelled or failed: {ex.Message}");
            MessageBox.Show(
                $"Could not add firewall rules: {ex.Message}",
                "WakeUpOnLan-xion Firewall",
                MessageBoxButtons.OK,
                MessageBoxIcon.Warning
            );
        }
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
                key.SetValue(RunValueName, $"\"{exePath}\" --minimized");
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
        _showWaitHandle.Unregister(null);
        _showEvent.Dispose();
        _server.Dispose();
        _statusForm.Dispose();
        _trayIcon.Visible = false;
        _trayIcon.Dispose();
        base.ExitThreadCore();
    }
}

internal sealed class UnlockSetupForm : Form
{
    private readonly TextBox _pairingBox;
    private readonly TextBox _domainBox;
    private readonly TextBox _userBox;
    private readonly TextBox _passBox;
    private readonly Label _credStatus;

    public UnlockSetupForm()
    {
        Text = "Fingerprint Unlock Setup";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        StartPosition = FormStartPosition.CenterParent;
        ClientSize = new Size(430, 355);
        BackColor = Color.FromArgb(12, 12, 16);
        ForeColor = Color.White;
        Font = new Font("Segoe UI", 9.5f);

        var lblPair = new Label { Text = "Pairing Key (enter this in the Android app):", Location = new Point(20, 16), AutoSize = true };
        _pairingBox = new TextBox
        {
            Text = UnlockService.GetOrCreatePairingKey(),
            ReadOnly = true,
            Location = new Point(20, 40),
            Size = new Size(275, 25),
            BackColor = Color.FromArgb(24, 24, 28),
            ForeColor = Color.FromArgb(100, 210, 255),
            Font = new Font("Consolas", 9.5f)
        };
        var btnCopy = new Button { Text = "Copy", Location = new Point(305, 39), Size = new Size(50, 26), FlatStyle = FlatStyle.Flat };
        btnCopy.Click += (_, _) => Clipboard.SetText(_pairingBox.Text);

        var btnRegen = new Button { Text = "New", Location = new Point(360, 39), Size = new Size(50, 26), FlatStyle = FlatStyle.Flat };
        btnRegen.Click += (_, _) => _pairingBox.Text = UnlockService.RegeneratePairingKey();

        var lblCreds = new Label { Text = "Windows Account (encrypted locally with DPAPI):", Location = new Point(20, 82), AutoSize = true };
        var lblDom = new Label { Text = "Domain / PC:", Location = new Point(20, 110), AutoSize = true, ForeColor = Color.Gainsboro };
        _domainBox = new TextBox { Text = Environment.UserDomainName, Location = new Point(120, 107), Size = new Size(290, 25), BackColor = Color.FromArgb(24, 24, 28), ForeColor = Color.White };

        var lblUser = new Label { Text = "Username:", Location = new Point(20, 144), AutoSize = true, ForeColor = Color.Gainsboro };
        _userBox = new TextBox { Text = Environment.UserName, Location = new Point(120, 141), Size = new Size(290, 25), BackColor = Color.FromArgb(24, 24, 28), ForeColor = Color.White };

        var lblPass = new Label { Text = "Password:", Location = new Point(20, 178), AutoSize = true, ForeColor = Color.Gainsboro };
        _passBox = new TextBox { UseSystemPasswordChar = true, Location = new Point(120, 175), Size = new Size(290, 25), BackColor = Color.FromArgb(24, 24, 28), ForeColor = Color.White };

        _credStatus = new Label
        {
            Text = UnlockService.HasStoredCredentials() ? "Saved credentials: Configured" : "Saved credentials: Not set yet",
            Location = new Point(20, 214),
            AutoSize = true,
            ForeColor = UnlockService.HasStoredCredentials() ? Color.FromArgb(80, 220, 130) : Color.FromArgb(255, 180, 70)
        };

        var btnSaveCreds = new Button
        {
            Text = "Save Encrypted Credentials",
            Location = new Point(20, 244),
            Size = new Size(390, 34),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.White,
            ForeColor = Color.Black
        };
        btnSaveCreds.Click += (_, _) =>
        {
            if (string.IsNullOrWhiteSpace(_userBox.Text) || string.IsNullOrEmpty(_passBox.Text))
            {
                MessageBox.Show("Username and password are required.", "Fingerprint Unlock", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            UnlockService.SaveCredentials(_userBox.Text.Trim(), _domainBox.Text.Trim(), _passBox.Text);
            _passBox.Clear();
            _credStatus.Text = "Saved credentials: Configured";
            _credStatus.ForeColor = Color.FromArgb(80, 220, 130);
            MessageBox.Show("Credentials encrypted with DPAPI and saved.", "Fingerprint Unlock", MessageBoxButtons.OK, MessageBoxIcon.Information);
        };

        var btnInstallProvider = new Button
        {
            Text = "Install / Register Windows Unlock Provider (Admin)",
            Location = new Point(20, 290),
            Size = new Size(390, 34),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(28, 36, 48),
            ForeColor = Color.White
        };
        btnInstallProvider.Click += async (_, _) =>
        {
            btnInstallProvider.Enabled = false;
            btnInstallProvider.Text = "Installing Credential Provider...";
            try
            {
                await InstallCredentialProviderAsync();
            }
            finally
            {
                btnInstallProvider.Text = "Install / Register Windows Unlock Provider (Admin)";
                btnInstallProvider.Enabled = true;
            }
        };

        Controls.AddRange(
        [
            lblPair, _pairingBox, btnCopy, btnRegen,
            lblCreds, lblDom, _domainBox, lblUser, _userBox, lblPass, _passBox,
            _credStatus, btnSaveCreds, btnInstallProvider
        ]);
    }

    private static async Task InstallCredentialProviderAsync()
    {
        var baseDir = AppContext.BaseDirectory;
        var dllPath = Path.Combine(baseDir, "WakeUpOnLanCredProvider.dll");
        if (!File.Exists(dllPath))
        {
            try
            {
                var downloadUrl = $"https://github.com/{UpdateService.GitHubRepo}/releases/latest/download/WakeUpOnLanCredProvider.dll";
                using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
                http.DefaultRequestHeaders.UserAgent.ParseAdd($"WakeUpOnLan-xion/{UpdateService.CurrentVersionString}");
                var bytes = await http.GetByteArrayAsync(downloadUrl);
                await File.WriteAllBytesAsync(dllPath, bytes);
            }
            catch (Exception ex)
            {
                MessageBox.Show(
                    $"Failed to download WakeUpOnLanCredProvider.dll:\n{ex.Message}",
                    "Download Failed",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Error
                );
                return;
            }
        }

        var sys32Dll = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), "WakeUpOnLanCredProvider.dll");
        var clsid = UnlockService.CredProviderClsid;
        var cmd =
            $"copy /Y \"{dllPath}\" \"{sys32Dll}\" && " +
            $"reg add \"HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Authentication\\Credential Providers\\{clsid}\" /ve /d \"WakeUpOnLan-xion Unlock\" /f && " +
            $"reg add \"HKLM\\SOFTWARE\\Classes\\CLSID\\{clsid}\" /ve /d \"WakeUpOnLan-xion Unlock\" /f && " +
            $"reg add \"HKLM\\SOFTWARE\\Classes\\CLSID\\{clsid}\\InprocServer32\" /ve /d \"WakeUpOnLanCredProvider.dll\" /f && " +
            $"reg add \"HKLM\\SOFTWARE\\Classes\\CLSID\\{clsid}\\InprocServer32\" /v ThreadingModel /d Apartment /f";

        try
        {
            var proc = Process.Start(new ProcessStartInfo("cmd.exe", $"/c {cmd}")
            {
                Verb = "runas",
                UseShellExecute = true,
                WindowStyle = ProcessWindowStyle.Hidden
            });
            proc?.WaitForExit(10000);
            if (proc?.ExitCode == 0)
            {
                MessageBox.Show("Windows Credential Provider registered successfully!", "WakeUpOnLan-xion", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }
        catch (Exception ex)
        {
            MessageBox.Show($"Registration failed: {ex.Message}", "WakeUpOnLan-xion", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}
