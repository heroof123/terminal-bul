using System;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace TerminalBul.Windows
{
    internal sealed class AlarmAuthority : IDisposable
    {
        internal const int RsaBytes = 256;
        private const int PanelRole = 1;
        private const int CertificateBodyBytes = 16 + 4 + 8 + 8 + RsaBytes;
        private const string CertificateDomain = "TerminalBul/delegate/v1|";
        private readonly RSACryptoServiceProvider key;
        private readonly string auditPath;

        private AlarmAuthority(RSACryptoServiceProvider key, string auditPath)
        {
            this.key = key;
            this.auditPath = auditPath;
        }

        internal static AlarmAuthority Open(string directory)
        {
            Directory.CreateDirectory(directory);
            string path = Path.Combine(directory, "AlarmAuthority.bin");
            var key = new RSACryptoServiceProvider(2048, new CspParameters(24)) { PersistKeyInCsp = false };
            try
            {
                if (File.Exists(path))
                {
                    byte[] blob = ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser);
                    try { key.ImportCspBlob(blob); }
                    finally { Array.Clear(blob, 0, blob.Length); }
                }
                else
                {
                    byte[] blob = key.ExportCspBlob(true);
                    try
                    {
                        byte[] encrypted = ProtectedData.Protect(blob, null, DataProtectionScope.CurrentUser);
                        string temporary = path + "." + Guid.NewGuid().ToString("N");
                        try
                        {
                            File.WriteAllBytes(temporary, encrypted);
                            File.Move(temporary, path);
                        }
                        finally { if (File.Exists(temporary)) File.Delete(temporary); }
                    }
                    finally { Array.Clear(blob, 0, blob.Length); }
                }
                RSAParameters parameters = key.ExportParameters(false);
                if (key.PublicOnly || !ValidModulus(parameters.Modulus)
                    || !parameters.Exponent.SequenceEqual(new byte[] { 1, 0, 1 }))
                    throw new CryptographicException("Invalid alarm authority key.");
                return new AlarmAuthority(key, Path.Combine(directory, "AlarmAudit.tsv"));
            }
            catch
            {
                key.Dispose();
                throw;
            }
        }

        internal byte[] PublicModulus { get { return key.ExportParameters(false).Modulus; } }

        internal string SetupCode()
        {
            using (var hash = SHA256.Create())
            {
                byte[] bytes = hash.ComputeHash(PublicModulus);
                return string.Join("-", Enumerable.Range(0, 4)
                    .Select(i => BitConverter.ToString(bytes, i * 2, 2).Replace("-", "")));
            }
        }

        internal byte[] SignProvision(string type, Guid sender, Guid target, long stamp, Guid nonce, byte[] body)
        {
            byte[] payload = ProvisionHeader(type, sender, target, stamp, nonce).Concat(body).ToArray();
            return body.Concat(Sign(payload)).ToArray();
        }

        internal static bool VerifyProvision(Wire.Message message, byte[] modulus, int bodyBytes)
        {
            if (!ValidModulus(modulus) || message.Payload.Length != bodyBytes + RsaBytes) return false;
            byte[] header = ProvisionHeader(message.Type, message.Sender, message.Target.Value, message.Stamp, message.Nonce);
            byte[] payload = header.Concat(message.Payload.Take(bodyBytes)).ToArray();
            try
            {
                using (var peer = new RSACryptoServiceProvider(new CspParameters(24)) { PersistKeyInCsp = false })
                {
                    peer.ImportParameters(new RSAParameters { Modulus = modulus, Exponent = new byte[] { 1, 0, 1 } });
                    return peer.VerifyData(payload, CryptoConfig.MapNameToOID("SHA256"),
                        message.Payload.Skip(bodyBytes).ToArray());
                }
            }
            catch (CryptographicException) { return false; }
        }

        private static byte[] ProvisionHeader(string type, Guid sender, Guid target, long stamp, Guid nonce)
        {
            return Encoding.ASCII.GetBytes(string.Join("|", "TerminalBul/provision/v1", type, sender.ToString("D"),
                target.ToString("D"), stamp.ToString(CultureInfo.InvariantCulture), nonce.ToString("D"), ""));
        }

        internal byte[] SignRing(Guid sender, Guid target, long stamp, Guid nonce)
        {
            string message = string.Join("|", "TerminalBul/ring/v1", PanelRole.ToString(CultureInfo.InvariantCulture),
                sender.ToString("D"), target.ToString("D"), stamp.ToString(CultureInfo.InvariantCulture), nonce.ToString("D"));
            byte[] signature = Sign(Encoding.ASCII.GetBytes(message));
            byte[] payload = new byte[1 + RsaBytes];
            payload[0] = PanelRole;
            Buffer.BlockCopy(signature, 0, payload, 1, signature.Length);
            return payload;
        }

        internal byte[] Grant(byte[] modulus, Guid terminalId, IPAddress address, int days)
        {
            if (address.AddressFamily != AddressFamily.InterNetwork || days < 1 || days > 90
                || !ValidModulus(modulus))
                throw new ArgumentException("Invalid terminal key, address or duration.");

            var issued = DateTimeOffset.UtcNow;
            var expires = issued.AddDays(days);
            byte[] body = new byte[CertificateBodyBytes];
            Buffer.BlockCopy(UuidBytes(terminalId), 0, body, 0, 16);
            Buffer.BlockCopy(address.GetAddressBytes(), 0, body, 16, 4);
            WriteLong(body, 20, issued.ToUnixTimeMilliseconds());
            WriteLong(body, 28, expires.ToUnixTimeMilliseconds());
            Buffer.BlockCopy(modulus, 0, body, 36, RsaBytes);
            byte[] signature = Sign(Encoding.ASCII.GetBytes(CertificateDomain).Concat(body).ToArray());
            if (!Audit("GRANT", terminalId, address, expires.ToString("O", CultureInfo.InvariantCulture)))
                throw new IOException("Could not log the delegation.");
            return body.Concat(signature).ToArray();
        }

        internal bool Audit(string action, Guid terminal, IPAddress address, string result)
        {
            try
            {
                string line = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture) + "\t"
                    + action + "\t" + terminal.ToString("D") + "\t" + address + "\t" + result + Environment.NewLine;
                File.AppendAllText(auditPath, line, new UTF8Encoding(false));
                return true;
            }
            catch (IOException) { return false; }
            catch (UnauthorizedAccessException) { return false; }
        }

        private byte[] Sign(byte[] payload)
        {
            byte[] signature = key.SignData(payload, CryptoConfig.MapNameToOID("SHA256"));
            if (signature.Length != RsaBytes) throw new CryptographicException("Unexpected RSA signature size.");
            return signature;
        }

        private static bool ValidModulus(byte[] bytes)
        {
            return bytes.Length == RsaBytes && (bytes[0] & 128) != 0 && (bytes[bytes.Length - 1] & 1) != 0;
        }

        private static byte[] UuidBytes(Guid id)
        {
            string hex = id.ToString("N");
            var bytes = new byte[16];
            for (int i = 0; i < bytes.Length; i++) bytes[i] = Convert.ToByte(hex.Substring(i * 2, 2), 16);
            return bytes;
        }

        private static void WriteLong(byte[] bytes, int offset, long value)
        {
            for (int i = 0; i < 8; i++) bytes[offset + i] = (byte)(value >> (56 - i * 8));
        }

        public void Dispose() { key.Dispose(); }
    }
}
