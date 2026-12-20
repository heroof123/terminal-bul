using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace TerminalBul.Windows
{
    internal static class Wire
    {
        internal const int Port = 38484;
        internal const int MinGroupKeyLength = 9;
        internal const string PanelQuery = "PANEL";
        private const int MaxPacket = 1400;
        private static readonly UTF8Encoding Utf8 = new UTF8Encoding(false, true);

        internal sealed class Message
        {
            internal string Type;
            internal Guid Sender;
            internal Guid? Target;
            internal Guid Nonce;
            internal string Data;
            internal long Stamp;
            internal byte[] Payload;
        }

        internal static byte[] Encode(string type, Guid sender, Guid? target, Guid nonce, string data, string key)
        {
            return Encode(type, sender, target, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), nonce, Utf8.GetBytes(data), key);
        }

        internal static byte[] Encode(string type, Guid sender, Guid? target, long stamp, Guid nonce, byte[] payload, string key)
        {
            string text = string.Join("|", "TF1", type, sender.ToString("D"),
                target.HasValue ? target.Value.ToString("D") : "*",
                stamp.ToString(System.Globalization.CultureInfo.InvariantCulture), nonce.ToString("D"), Base64Url(payload));
            using (var mac = new HMACSHA256(Utf8.GetBytes(key)))
                return Utf8.GetBytes(text + "|" + Base64Url(mac.ComputeHash(Utf8.GetBytes(text))));
        }

        internal static Message Decode(byte[] bytes, string key, long now)
        {
            if (bytes.Length == 0 || bytes.Length > MaxPacket) return null;
            try
            {
                string text = Utf8.GetString(bytes);
                string[] fields = text.Split('|');
                if (fields.Length != 8 || fields[0] != "TF1") return null;
                switch (fields[1])
                {
                    case "HELLO": case "HERE": case "SRING": case "ACK":
                    case "OFFER": case "PAIR": case "GRANTQ": case "GRANTR": case "GRANT": case "GRANTOK": break;
                    default: return null;
                }
                Guid sender, target, nonce;
                long stamp;
                if (!Guid.TryParseExact(fields[2], "D", out sender)
                    || !Guid.TryParseExact(fields[5], "D", out nonce)
                    || !long.TryParse(fields[4], System.Globalization.NumberStyles.None,
                        System.Globalization.CultureInfo.InvariantCulture, out stamp)
                    || stamp < now - 60000 || stamp > now + 60000) return null;
                Guid? destination = null;
                if (fields[3] != "*")
                {
                    if (!Guid.TryParseExact(fields[3], "D", out target)) return null;
                    destination = target;
                }
                byte[] expected;
                using (var mac = new HMACSHA256(Utf8.GetBytes(key)))
                    expected = mac.ComputeHash(Utf8.GetBytes(text.Substring(0, text.LastIndexOf('|'))));
                byte[] received = DecodeBase64(fields[7]);
                if (received.Length != expected.Length) return null;
                int difference = 0;
                for (int i = 0; i < expected.Length; i++) difference |= received[i] ^ expected[i];
                if (difference != 0) return null;
                byte[] payload = DecodeBase64(fields[6]);
                string data = fields[1] == "HELLO" || fields[1] == "HERE" || fields[1] == "ACK" || fields[1] == "PAIR"
                    ? Utf8.GetString(payload) : "";
                if (data.Length > 160) return null;
                return new Message { Type = fields[1], Sender = sender, Target = destination, Nonce = nonce,
                    Stamp = stamp, Data = data, Payload = payload };
            }
            catch (ArgumentException) { return null; }
            catch (FormatException) { return null; }
        }

        internal static string Base64Url(byte[] data)
        {
            return Convert.ToBase64String(data).TrimEnd('=').Replace('+', '-').Replace('/', '_');
        }

        internal static byte[] DecodeBase64(string value)
        {
            string base64 = value.Replace('-', '+').Replace('_', '/');
            return Convert.FromBase64String(base64.PadRight((base64.Length + 3) / 4 * 4, '='));
        }
    }

    internal sealed class LanAdapter
    {
        internal readonly string Id;
        internal readonly string Name;
        internal readonly IPAddress Address;
        internal readonly IPAddress Mask;
        internal readonly bool HasGateway;

        internal LanAdapter(string id, string name, IPAddress address, IPAddress mask, bool hasGateway)
        {
            Id = id;
            Name = name;
            Address = address;
            Mask = mask;
            HasGateway = hasGateway;
        }

        internal IPAddress Broadcast
        {
            get
            {
                byte[] address = Address.GetAddressBytes();
                byte[] mask = Mask.GetAddressBytes();
                for (int i = 0; i < 4; i++) address[i] = (byte)(address[i] | ~mask[i]);
                return new IPAddress(address);
            }
        }

        internal bool Contains(IPAddress other)
        {
            if (other.AddressFamily != AddressFamily.InterNetwork) return false;
            byte[] address = Address.GetAddressBytes();
            byte[] mask = Mask.GetAddressBytes();
            byte[] candidate = other.GetAddressBytes();
            for (int i = 0; i < 4; i++)
                if ((address[i] & mask[i]) != (candidate[i] & mask[i])) return false;
            return true;
        }

        internal bool CanTarget(IPAddress other)
        {
            return Contains(other) && !Address.Equals(other) && !Broadcast.Equals(other)
                && other.GetAddressBytes()[0] > 0 && other.GetAddressBytes()[0] < 224;
        }

        internal static LanAdapter[] Available()
        {
            var items = new List<LanAdapter>();
            foreach (NetworkInterface adapter in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (adapter.OperationalStatus != OperationalStatus.Up
                    || adapter.NetworkInterfaceType == NetworkInterfaceType.Loopback
                    || adapter.NetworkInterfaceType == NetworkInterfaceType.Tunnel) continue;
                IPInterfaceProperties properties = adapter.GetIPProperties();
                bool gateway = properties.GatewayAddresses.Any(entry => entry.Address.AddressFamily == AddressFamily.InterNetwork
                    && !entry.Address.Equals(IPAddress.Any));
                foreach (UnicastIPAddressInformation entry in properties.UnicastAddresses)
                {
                    if (entry.Address.AddressFamily != AddressFamily.InterNetwork
                        || IPAddress.IsLoopback(entry.Address) || entry.IPv4Mask.Equals(IPAddress.Any)) continue;
                    items.Add(new LanAdapter(adapter.Id, adapter.Name, entry.Address, entry.IPv4Mask, gateway));
                }
            }
            return items.OrderByDescending(item => item.HasGateway).ThenBy(item => item.Name).ToArray();
        }

        public override string ToString() { return Name + "  ·  " + Address; }
    }

    internal sealed class KnownTerminal
    {
        internal Guid Id;
        internal string Name;
        internal IPAddress Address;
    }

    internal sealed class LanSession : IDisposable
    {
        internal sealed class Device
        {
            internal Guid Id;
            internal string Name;
            internal IPAddress Address;
            internal int Battery;
            internal DateTime? SeenAt;
            internal long LastDirectQuery = -DirectQueryInterval;
            internal long SeenTicks;
            internal Guid DiscoveryNonce;
            internal bool HeardViaDirectQuery;
            internal string Result;
            internal bool Pending;
            internal string PanelState;
            internal bool Assigning;
            internal long NextOffer;
            internal Guid OfferNonce;
        }

        private sealed class Query
        {
            internal long Until;
            internal IPAddress Address;
            internal Guid? DeviceId;
        }

        private sealed class RingRequest
        {
            internal Guid DeviceId;
            internal IPAddress Address;
            internal long Until;
        }

        private sealed class GrantRequest
        {
            internal Device Device;
            internal IPAddress Address;
            internal int Days;
            internal long Until;
            internal byte[] Modulus;
        }

        private readonly LanAdapter adapter;
        private readonly string key;
        private readonly Guid controller;
        private readonly AlarmAuthority authority;
        private readonly UdpClient udp;
        private readonly Stopwatch clock = Stopwatch.StartNew();
        private readonly Dictionary<Guid, Query> queries = new Dictionary<Guid, Query>();
        private readonly Dictionary<Guid, RingRequest> rings = new Dictionary<Guid, RingRequest>();
        private readonly Dictionary<Guid, Device> devices = new Dictionary<Guid, Device>();
        private readonly Dictionary<Guid, GrantRequest> grants = new Dictionary<Guid, GrantRequest>();
        private readonly Queue<Guid> queuedRings = new Queue<Guid>();
        internal const int DeviceLimit = 500;
        private const int RingsPerTick = 8;
        private const int DirectQueriesPerTick = 8;
        private const long DirectQueryInterval = 10000;
        private const long BroadcastInterval = 12000;
        private const long DiscoveryTimeout = 8000;
        private const long OnlineWindow = 40000;
        private long nextBroadcast = BroadcastInterval;

        internal LanSession(LanAdapter adapter, string key, Guid controller, IEnumerable<KnownTerminal> remembered = null,
            AlarmAuthority authority = null)
        {
            this.adapter = adapter;
            this.key = key;
            if (key.Length < Wire.MinGroupKeyLength) throw new ArgumentException("Group key is too short.", "key");
            this.controller = controller;
            this.authority = authority;
            if (remembered != null)
            {
                foreach (KnownTerminal terminal in remembered.Where(item => adapter.CanTarget(item.Address)).Take(DeviceLimit))
                {
                    devices[terminal.Id] = new Device
                    {
                        Id = terminal.Id, Name = terminal.Name, Address = terminal.Address, Battery = -1
                    };
                }
            }
            udp = new UdpClient(new IPEndPoint(adapter.Address, 0));
            try
            {
                udp.EnableBroadcast = true;
                udp.Client.Blocking = false;
            }
            catch
            {
                udp.Close();
                throw;
            }
        }

        internal IEnumerable<Device> Devices { get { return devices.Values; } }
        internal bool IsOnline(Device device) { return device.SeenAt.HasValue && clock.ElapsedMilliseconds - device.SeenTicks < OnlineWindow; }

        internal void Broadcast()
        {
            nextBroadcast = clock.ElapsedMilliseconds + BroadcastInterval;
            Discover(adapter.Broadcast, null, null);
        }

        internal bool Find(IPAddress address)
        {
            if (!adapter.CanTarget(address)) return false;
            Discover(address, address, null);
            return true;
        }

        private void Discover(IPAddress destination, IPAddress expectedSender, Guid? expectedDevice)
        {
            Guid nonce = Guid.NewGuid();
            Send("HELLO", null, nonce, Wire.PanelQuery, destination);
            queries[nonce] = new Query {
                Address = expectedSender, DeviceId = expectedDevice, Until = clock.ElapsedMilliseconds + DiscoveryTimeout
            };
        }

        internal bool DispatchingGroup { get { return queuedRings.Count != 0; } }

        internal bool CanRing(Device device) { return authority != null && IsOnline(device) && !device.Pending; }

        internal int QueueRings(IEnumerable<Guid> confirmedIds)
        {
            if (DispatchingGroup) return 0;
            foreach (Guid id in confirmedIds.Distinct())
            {
                Device device;
                if (devices.TryGetValue(id, out device) && CanRing(device)) queuedRings.Enqueue(id);
            }
            return queuedRings.Count;
        }

        internal bool Ring(Guid id)
        {
            Device device;
            if (!devices.TryGetValue(id, out device) || !CanRing(device)) return false;
            Guid nonce = Guid.NewGuid();
            long stamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            byte[] signature;
            try { signature = authority.SignRing(controller, id, stamp, nonce); }
            catch (CryptographicException)
            {
                device.Result = "Alarm imzası oluşturulamadı";
                return false;
            }
            if (!authority.Audit("RING_REQUEST", id, device.Address, nonce.ToString("D")))
            {
                device.Result = "Alarm kaydı yazılamadı";
                return false;
            }
            byte[] bytes = Wire.Encode("SRING", controller, id, stamp, nonce, signature, key);
            udp.Send(bytes, bytes.Length, new IPEndPoint(device.Address, Wire.Port));
            rings[nonce] = new RingRequest { DeviceId = id, Address = device.Address, Until = clock.ElapsedMilliseconds + 5000 };
            device.Pending = true;
            device.Result = "Onay bekleniyor…";
            return true;
        }

        internal bool CanGrant(Device device)
        {
            return authority != null && IsOnline(device) && device.PanelState == "OK" && !device.Assigning;
        }

        internal bool Assign(Device device, IPAddress address, int days)
        {
            Device active;
            if (!devices.TryGetValue(device.Id, out active) || active != device
                || !CanGrant(device) || !device.Address.Equals(address)) return false;
            Guid nonce = Guid.NewGuid();
            try
            {
                SendProvision("GRANTQ", device.Id, nonce, new byte[0], address);
                grants.Add(nonce, new GrantRequest { Device = device, Address = address, Days = days,
                    Until = clock.ElapsedMilliseconds + 20000 });
                device.Assigning = true;
                device.Result = "Atama onayı bekleniyor…";
                return true;
            }
            catch (CryptographicException) { device.Result = "Atama imzası oluşturulamadı"; }
            catch (SocketException) { device.Result = "Atama gönderilemedi"; }
            return false;
        }

        private void RecordGrant(Wire.Message message, IPAddress address)
        {
            GrantRequest request;
            if (!grants.TryGetValue(message.Nonce, out request) || request.Until <= clock.ElapsedMilliseconds
                || message.Sender != request.Device.Id || !address.Equals(request.Address)) return;
            if (!address.Equals(request.Device.Address))
            {
                FinishGrant(message.Nonce, request, "IP değişti. Yeniden yetki verin.");
                return;
            }

            if (message.Type == "GRANTOK")
            {
                if (request.Modulus == null || !AlarmAuthority.VerifyProvision(message, request.Modulus, 0)) return;
                FinishGrant(message.Nonce, request, "Alarm yetkisi etkin · " + request.Days + " gün");
                authority.Audit("GRANT_ACK", request.Device.Id, address, message.Nonce.ToString("D"));
                return;
            }

            if (request.Modulus != null || message.Payload.Length != AlarmAuthority.RsaBytes * 2) return;
            byte[] modulus = message.Payload.Take(AlarmAuthority.RsaBytes).ToArray();
            if (!AlarmAuthority.VerifyProvision(message, modulus, AlarmAuthority.RsaBytes)) return;
            try
            {
                byte[] certificate = authority.Grant(modulus, request.Device.Id, address, request.Days);
                SendProvision("GRANT", request.Device.Id, message.Nonce, certificate, address);
                request.Modulus = modulus;
                request.Until = clock.ElapsedMilliseconds + 10000;
            }
            catch (CryptographicException) { FinishGrant(message.Nonce, request, "Yetki imzalanamadı"); }
            catch (System.IO.IOException) { FinishGrant(message.Nonce, request, "Yetki kaydı yazılamadı"); }
            catch (SocketException) { FinishGrant(message.Nonce, request, "Yetki gönderilemedi"); }
        }

        private void FinishGrant(Guid nonce, GrantRequest request, string result)
        {
            grants.Remove(nonce);
            request.Device.Assigning = false;
            request.Device.Result = result;
        }

        private void RecordPairing(Wire.Message message, IPAddress address)
        {
            Device device;
            if (!devices.TryGetValue(message.Sender, out device) || message.Nonce != device.OfferNonce
                || !address.Equals(device.Address) || !IsOnline(device)) return;
            if (message.Data != "OK" && message.Data != "CODE" && message.Data != "OTHER") return;
            device.PanelState = message.Data;
            device.NextOffer = clock.ElapsedMilliseconds + (message.Data == "OK" ? 60000 : 6000);
        }

        private void SendProvision(string type, Guid target, Guid nonce, byte[] body, IPAddress address)
        {
            long stamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            byte[] payload = authority.SignProvision(type, controller, target, stamp, nonce, body);
            SendPayload(type, target, nonce, payload, address, stamp);
        }

        internal void Tick()
        {
            DrainSocket();
            long now = clock.ElapsedMilliseconds;
            foreach (Guid nonce in grants.Where(pair => pair.Value.Until <= now).Select(pair => pair.Key).ToArray())
                FinishGrant(nonce, grants[nonce], "Atama onayı gelmedi. Yeniden deneyin.");
            foreach (Guid nonce in queries.Where(pair => pair.Value.Until <= now).Select(pair => pair.Key).ToArray())
                queries.Remove(nonce);
            foreach (Guid nonce in rings.Where(pair => pair.Value.Until <= now).Select(pair => pair.Key).ToArray())
            {
                Device device = devices[rings[nonce].DeviceId];
                device.Pending = false;
                device.Result = "Cihazdan onay gelmedi";
                if (authority != null) authority.Audit("ACK_TIMEOUT", device.Id, rings[nonce].Address, nonce.ToString("D"));
                rings.Remove(nonce);
            }
            for (int count = 0; count < RingsPerTick && queuedRings.Count > 0; count++)
                Ring(queuedRings.Dequeue());
            if (now >= nextBroadcast) Broadcast();
            ProbeKnownTerminals(now);
        }

        private void ProbeKnownTerminals(long now)
        {
            // Broadcasts discover new devices. Direct queries keep known devices reachable.
            var due = devices.Values.Where(device => now - device.LastDirectQuery >= DirectQueryInterval
                    && (!device.SeenAt.HasValue || now - device.SeenTicks >= BroadcastInterval))
                .OrderBy(device => device.LastDirectQuery).Take(DirectQueriesPerTick);
            foreach (Device device in due)
            {
                device.LastDirectQuery = now;
                Discover(device.Address, device.Address, device.Id);
            }
        }

        private void DrainSocket()
        {
            var source = new IPEndPoint(IPAddress.Any, 0);
            for (int count = 0; count < 128 && udp.Client.Poll(0, SelectMode.SelectRead); count++)
            {
                try
                {
                    byte[] bytes = udp.Receive(ref source);
                    if (source.Port != Wire.Port || !adapter.CanTarget(source.Address)) continue;
                    Wire.Message message = Wire.Decode(bytes, key, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                    if (message == null || message.Sender == controller || message.Target != controller) continue;
                    if (message.Type == "HERE") RecordDevice(message, source.Address);
                    if (message.Type == "ACK") RecordAck(message, source.Address);
                    if (message.Type == "PAIR") RecordPairing(message, source.Address);
                    if (message.Type == "GRANTR" || message.Type == "GRANTOK") RecordGrant(message, source.Address);
                }
                catch (SocketException error)
                {
                    if (error.SocketErrorCode == SocketError.WouldBlock) return;
                    if (error.SocketErrorCode != SocketError.ConnectionReset) throw;
                }
            }
        }

        private void RecordDevice(Wire.Message message, IPAddress address)
        {
            long now = clock.ElapsedMilliseconds;
            Query query;
            if (!queries.TryGetValue(message.Nonce, out query) || query.Until <= now
                || (query.Address != null && !query.Address.Equals(address))
                || (query.DeviceId.HasValue && query.DeviceId.Value != message.Sender)) return;
            int colon = message.Data.IndexOf(':');
            int charge;
            if (colon < 1 || !int.TryParse(message.Data.Substring(0, colon), out charge)
                || charge < -1 || charge > 100) return;
            string name = message.Data.Substring(colon + 1);
            if (name.Length == 0 || name.Length > 40) return;
            Device device;
            if (!devices.TryGetValue(message.Sender, out device))
            {
                if (devices.Count >= DeviceLimit)
                {
                    Device oldest = devices.Values.Where(item => !IsOnline(item) && !item.Pending && !item.Assigning)
                        .OrderBy(item => item.SeenAt.HasValue).ThenBy(item => item.SeenTicks).FirstOrDefault();
                    if (oldest == null) return;
                    devices.Remove(oldest.Id);
                }
                device = new Device { Id = message.Sender };
                devices.Add(device.Id, device);
            }
            if (device.DiscoveryNonce == message.Nonce) return;
            device.DiscoveryNonce = message.Nonce;
            device.HeardViaDirectQuery = query.Address != null;
            if (!address.Equals(device.Address) || !IsOnline(device))
            {
                device.PanelState = null;
                device.NextOffer = 0;
                device.OfferNonce = Guid.Empty;
            }
            device.Name = name;
            device.Address = address;
            device.Battery = charge;
            device.SeenAt = DateTime.Now;
            device.SeenTicks = now;
            if (authority != null && now >= device.NextOffer)
            {
                device.OfferNonce = Guid.NewGuid();
                SendPayload("OFFER", device.Id, device.OfferNonce, authority.PublicModulus, address,
                    DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                device.NextOffer = now + 6000;
            }
        }

        private void RecordAck(Wire.Message message, IPAddress address)
        {
            RingRequest request;
            if (!rings.TryGetValue(message.Nonce, out request) || request.Until <= clock.ElapsedMilliseconds
                || message.Sender != request.DeviceId || !address.Equals(request.Address)
                || (message.Data != "OK" && message.Data != "ERROR")) return;
            rings.Remove(message.Nonce);
            Device device = devices[request.DeviceId];
            device.Pending = false;
            device.Result = message.Data == "OK" ? "Alarm başlatıldı · cihaz onayı" : "Cihaz alarmı başlatamadı";
            if (authority != null) authority.Audit("ACK_" + message.Data, device.Id, address, message.Nonce.ToString("D"));
        }

        private void Send(string type, Guid? target, Guid nonce, string data, IPAddress destination)
        {
            byte[] bytes = Wire.Encode(type, controller, target, nonce, data, key);
            udp.Send(bytes, bytes.Length, new IPEndPoint(destination, Wire.Port));
        }

        private void SendPayload(string type, Guid target, Guid nonce, byte[] payload, IPAddress address, long stamp)
        {
            byte[] bytes = Wire.Encode(type, controller, target, stamp, nonce, payload, key);
            udp.Send(bytes, bytes.Length, new IPEndPoint(address, Wire.Port));
        }

        public void Dispose() { udp.Close(); }
    }
}
