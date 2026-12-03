using System.Collections.Concurrent;
using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace WakeUpOnLanXion.Companion;

public sealed record StoredCredentials(string Username, string Domain, string Password);

public static class UnlockService
{
    public const string PipeName = "WakeUpOnLanUnlock";
    public const string CredProviderClsid = "{8A4E9C21-5F3B-4D7A-9E12-7B6C4D5E8F90}";

    private static readonly string DataDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
        "WakeUpOnLan-xion"
    );
    private static readonly string PairingKeyPath = Path.Combine(DataDir, "pairing.key");
    private static readonly string CredsPath = Path.Combine(DataDir, "creds.dat");

    private static readonly ConcurrentDictionary<string, DateTimeOffset> Nonces = new();

    public static string GetOrCreatePairingKey()
    {
        Directory.CreateDirectory(DataDir);
        if (File.Exists(PairingKeyPath))
        {
            var existing = File.ReadAllText(PairingKeyPath).Trim();
            if (existing.Length >= 32) return existing;
        }

        var key = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
        File.WriteAllText(PairingKeyPath, key);
        return key;
    }

    public static string RegeneratePairingKey()
    {
        Directory.CreateDirectory(DataDir);
        var key = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
        File.WriteAllText(PairingKeyPath, key);
        return key;
    }

    public static bool HasStoredCredentials() => File.Exists(CredsPath);

    public static void SaveCredentials(string username, string domain, string password)
    {
        Directory.CreateDirectory(DataDir);
        var json = JsonSerializer.Serialize(new StoredCredentials(username, domain, password));
        var plain = Encoding.UTF8.GetBytes(json);
        var protectedBytes = DpapiProtect(plain);
        File.WriteAllBytes(CredsPath, protectedBytes);
    }

    public static StoredCredentials? LoadCredentials()
    {
        if (!File.Exists(CredsPath)) return null;
        var protectedBytes = File.ReadAllBytes(CredsPath);
        var plain = DpapiUnprotect(protectedBytes);
        return JsonSerializer.Deserialize<StoredCredentials>(Encoding.UTF8.GetString(plain));
    }

    public static string IssueChallenge()
    {
        // Prune expired nonces
        var now = DateTimeOffset.UtcNow;
        foreach (var kv in Nonces)
        {
            if (kv.Value < now) Nonces.TryRemove(kv.Key, out _);
        }

        var nonce = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
        Nonces[nonce] = now.AddSeconds(30);
        return nonce;
    }

    public static (bool Ok, string Message) VerifyAndUnlock(string? macAddress, string? nonce, string? signatureHex)
    {
        if (string.IsNullOrWhiteSpace(macAddress) ||
            string.IsNullOrWhiteSpace(nonce) ||
            string.IsNullOrWhiteSpace(signatureHex))
        {
            return (false, "Missing MAC, nonce, or signature.");
        }

        if (!NetworkInfo.IsLocalMacAddress(macAddress))
        {
            return (false, "MAC address does not match this PC.");
        }

        if (!Nonces.TryRemove(nonce, out var expiry) || expiry < DateTimeOffset.UtcNow)
        {
            return (false, "Challenge expired or invalid.");
        }

        var pairingKey = GetOrCreatePairingKey();
        var payload = $"{nonce}|{macAddress.Trim().ToUpperInvariant()}";
        using var hmac = new HMACSHA256(Encoding.UTF8.GetBytes(pairingKey));
        var expected = hmac.ComputeHash(Encoding.UTF8.GetBytes(payload));

        byte[] provided;
        try
        {
            provided = Convert.FromHexString(signatureHex.Trim());
        }
        catch
        {
            return (false, "Invalid signature format.");
        }

        if (!CryptographicOperations.FixedTimeEquals(expected, provided))
        {
            return (false, "Invalid pairing signature.");
        }

        var creds = LoadCredentials();
        if (creds is null)
        {
            return (false, "Windows credentials are not configured on PC. Open Fingerprint Unlock Setup.");
        }

        try
        {
            SendToCredentialProviderPipe(creds);
            return (true, "Unlock signal sent to Windows Lock Screen.");
        }
        catch (Exception ex)
        {
            return (false, $"Credential Provider pipe not ready (is PC locked & DLL registered?): {ex.Message}");
        }
    }

    private static void SendToCredentialProviderPipe(StoredCredentials creds)
    {
        using var pipe = new NamedPipeClientStream(".", PipeName, PipeDirection.Out);
        pipe.Connect(3000);
        var message = $"{creds.Domain}\n{creds.Username}\n{creds.Password}\0";
        var bytes = Encoding.Unicode.GetBytes(message);
        pipe.Write(bytes, 0, bytes.Length);
        pipe.Flush();
    }

    #region DPAPI P/Invoke (crypt32.dll)

    private const int CRYPTPROTECT_LOCAL_MACHINE = 0x4;
    private const int CRYPTPROTECT_UI_FORBIDDEN = 0x1;

    [StructLayout(LayoutKind.Sequential)]
    private struct DATA_BLOB
    {
        public int cbData;
        public IntPtr pbData;
    }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CryptProtectData(
        ref DATA_BLOB pDataIn,
        string? szDataDescr,
        IntPtr pOptionalEntropy,
        IntPtr pvReserved,
        IntPtr pPromptStruct,
        int dwFlags,
        out DATA_BLOB pDataOut);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CryptUnprotectData(
        ref DATA_BLOB pDataIn,
        IntPtr ppszDataDescr,
        IntPtr pOptionalEntropy,
        IntPtr pvReserved,
        IntPtr pPromptStruct,
        int dwFlags,
        out DATA_BLOB pDataOut);

    [DllImport("kernel32.dll")]
    private static extern IntPtr LocalFree(IntPtr hMem);

    private static byte[] DpapiProtect(byte[] plain)
    {
        var inBlob = new DATA_BLOB { cbData = plain.Length, pbData = Marshal.AllocHGlobal(plain.Length) };
        try
        {
            Marshal.Copy(plain, 0, inBlob.pbData, plain.Length);
            if (!CryptProtectData(ref inBlob, "WakeUpOnLan-xion", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero,
                CRYPTPROTECT_LOCAL_MACHINE | CRYPTPROTECT_UI_FORBIDDEN, out var outBlob))
            {
                throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
            }
            try
            {
                var result = new byte[outBlob.cbData];
                Marshal.Copy(outBlob.pbData, result, 0, outBlob.cbData);
                return result;
            }
            finally
            {
                LocalFree(outBlob.pbData);
            }
        }
        finally
        {
            Marshal.FreeHGlobal(inBlob.pbData);
        }
    }

    private static byte[] DpapiUnprotect(byte[] cipher)
    {
        var inBlob = new DATA_BLOB { cbData = cipher.Length, pbData = Marshal.AllocHGlobal(cipher.Length) };
        try
        {
            Marshal.Copy(cipher, 0, inBlob.pbData, cipher.Length);
            if (!CryptUnprotectData(ref inBlob, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero,
                CRYPTPROTECT_UI_FORBIDDEN, out var outBlob))
            {
                throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
            }
            try
            {
                var result = new byte[outBlob.cbData];
                Marshal.Copy(outBlob.pbData, result, 0, outBlob.cbData);
                return result;
            }
            finally
            {
                LocalFree(outBlob.pbData);
            }
        }
        finally
        {
            Marshal.FreeHGlobal(inBlob.pbData);
        }
    }

    #endregion
}
