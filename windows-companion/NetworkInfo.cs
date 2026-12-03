using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace WakeUpOnLanXion.Companion;

public sealed record PcMetadata(
    string DeviceName,
    string MacAddress,
    string IpAddress,
    string SubnetMask
);

public static class NetworkInfo
{
    public static PcMetadata? GetPrimaryMetadata()
    {
        var candidates = NetworkInterface.GetAllNetworkInterfaces()
            .Where(ni =>
                ni.OperationalStatus == OperationalStatus.Up &&
                ni.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
                ni.NetworkInterfaceType != NetworkInterfaceType.Tunnel)
            .OrderByDescending(ni => ni.GetIPProperties().GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork))
            .ToList();

        foreach (var ni in candidates)
        {
            var props = ni.GetIPProperties();
            var unicast = props.UnicastAddresses
                .FirstOrDefault(u => u.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(u.Address));

            if (unicast is null) continue;

            var mac = FormatMac(ni.GetPhysicalAddress());
            if (string.IsNullOrEmpty(mac)) continue;

            return new PcMetadata(
                DeviceName: Environment.MachineName,
                MacAddress: mac,
                IpAddress: unicast.Address.ToString(),
                SubnetMask: unicast.IPv4Mask?.ToString() ?? "255.255.255.0"
            );
        }

        return null;
    }

    public static bool IsLocalMacAddress(string? macAddress)
    {
        if (string.IsNullOrWhiteSpace(macAddress)) return false;
        var normalizedTarget = NormalizeMac(macAddress);

        return NetworkInterface.GetAllNetworkInterfaces()
            .Where(ni => ni.NetworkInterfaceType != NetworkInterfaceType.Loopback)
            .Any(ni => NormalizeMac(FormatMac(ni.GetPhysicalAddress())) == normalizedTarget);
    }

    private static string FormatMac(PhysicalAddress address)
    {
        var bytes = address.GetAddressBytes();
        if (bytes.Length == 0) return string.Empty;
        return string.Join(":", bytes.Select(b => b.ToString("X2")));
    }

    private static string NormalizeMac(string mac) =>
        mac.Replace(":", "", StringComparison.Ordinal)
           .Replace("-", "", StringComparison.Ordinal)
           .Trim()
           .ToUpperInvariant();
}
