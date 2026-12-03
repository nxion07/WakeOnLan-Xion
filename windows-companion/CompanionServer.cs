using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace WakeUpOnLanXion.Companion;

public sealed record NetworkRequest(int? Request);

public sealed record DeviceCommandRequest(string? MacAddress, DeviceCommandType? Command);

public sealed class CompanionServer : IDisposable
{
    public const int Port = 20388;

    private readonly CancellationTokenSource _cts = new();
    private TcpListener? _tcpListener;
    private UdpClient? _udpClient;

    public void Start()
    {
        _tcpListener = new TcpListener(IPAddress.Any, Port);
        _tcpListener.Start();
        _ = Task.Run(() => RunTcpLoopAsync(_cts.Token));

        _udpClient = new UdpClient(Port);
        _ = Task.Run(() => RunUdpLoopAsync(_cts.Token));

        AppLogger.Info($"Listening on TCP and UDP port {Port}.");
    }

    private async Task RunTcpLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _tcpListener is not null)
        {
            try
            {
                var client = await _tcpListener.AcceptTcpClientAsync(ct);
                _ = Task.Run(() => HandleTcpClientAsync(client, ct), ct);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                AppLogger.Error($"TCP accept error: {ex.Message}");
            }
        }
    }

    private static async Task HandleTcpClientAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        await using (var stream = client.GetStream())
        {
            try
            {
                var buffer = new byte[512];
                var read = await stream.ReadAsync(buffer, ct);
                if (read <= 0) return;

                var text = Encoding.ASCII.GetString(buffer, 0, read);
                var req = JsonSerializer.Deserialize<NetworkRequest>(text);
                if (req?.Request is null)
                {
                    AppLogger.Info("Ignored non-metadata TCP packet.");
                    return;
                }

                var meta = NetworkInfo.GetPrimaryMetadata();
                if (meta is null)
                {
                    AppLogger.Error("No active IPv4 network interface found.");
                    return;
                }

                var json = JsonSerializer.Serialize(meta);
                var bytes = Encoding.ASCII.GetBytes(json);
                await stream.WriteAsync(bytes, ct);
                await stream.FlushAsync(ct);

                AppLogger.Info($"Sent metadata to {client.Client.RemoteEndPoint}: {json}");
            }
            catch (Exception ex)
            {
                AppLogger.Error($"TCP client error: {ex.Message}");
            }
        }
    }

    private async Task RunUdpLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _udpClient is not null)
        {
            try
            {
                var result = await _udpClient.ReceiveAsync(ct);
                var text = Encoding.ASCII.GetString(result.Buffer);
                var cmd = JsonSerializer.Deserialize<DeviceCommandRequest>(text);

                if (cmd?.Command is null || string.IsNullOrWhiteSpace(cmd.MacAddress))
                {
                    AppLogger.Info($"Ignored invalid UDP packet from {result.RemoteEndPoint}.");
                    continue;
                }

                if (!NetworkInfo.IsLocalMacAddress(cmd.MacAddress))
                {
                    AppLogger.Info($"Ignored UDP command for different MAC ({cmd.MacAddress}).");
                    continue;
                }

                AppLogger.Info($"Executing {cmd.Command.Value} requested by {result.RemoteEndPoint}.");
                PowerCommands.Execute(cmd.Command.Value);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                AppLogger.Error($"UDP receive error: {ex.Message}");
            }
        }
    }

    public void Dispose()
    {
        _cts.Cancel();
        _tcpListener?.Stop();
        _udpClient?.Close();
        _udpClient?.Dispose();
        _cts.Dispose();
    }
}
