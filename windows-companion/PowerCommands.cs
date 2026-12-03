using System.Diagnostics;
using System.Runtime.InteropServices;

namespace WakeUpOnLanXion.Companion;

public enum DeviceCommandType
{
    Shutdown = 0,
    Reboot = 1,
    Sleep = 2,
    Lock = 3
}

public static class PowerCommands
{
    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool LockWorkStation();

    public static void Execute(DeviceCommandType command)
    {
        switch (command)
        {
            case DeviceCommandType.Shutdown:
                RunShutdown("/s /f /t 0 /d u:0:0");
                break;
            case DeviceCommandType.Reboot:
                RunShutdown("/r /f /t 0 /d u:0:0");
                break;
            case DeviceCommandType.Sleep:
                Application.SetSuspendState(PowerState.Suspend, force: true, disableWakeEvent: false);
                break;
            case DeviceCommandType.Lock:
                LockWorkStation();
                break;
        }
    }

    private static void RunShutdown(string args)
    {
        Process.Start(new ProcessStartInfo("shutdown", args)
        {
            CreateNoWindow = true,
            UseShellExecute = false
        });
    }
}
