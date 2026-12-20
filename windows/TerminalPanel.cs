using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Diagnostics;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Windows.Forms;
using System.Xml.Linq;

namespace TerminalBul.Windows
{
    internal static class Program
    {
        [STAThread]
        private static void Main()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            using (var onePanel = new System.Threading.Mutex(false, @"Local\TerminalBulWindowsPanel"))
            {
                bool ownsMutex;
                try { ownsMutex = onePanel.WaitOne(0); }
                catch (System.Threading.AbandonedMutexException) { ownsMutex = true; }
                if (!ownsMutex) return;
                try { Application.Run(new PanelForm(PanelProfile.DefaultPath)); }
                finally { onePanel.ReleaseMutex(); }
            }
        }
    }

    internal sealed class PanelForm : Form
    {
        private static readonly Color Surface = Color.White;
        private static readonly Color Canvas = Color.FromArgb(243, 247, 244);
        private static readonly Color Ink = Color.FromArgb(20, 45, 38);
        private static readonly Color Accent = Color.FromArgb(18, 103, 71);
        private static readonly Color Tint = Color.FromArgb(227, 243, 233);
        private static readonly Color Muted = Color.FromArgb(74, 101, 91);

        private readonly PanelProfile profile;
        private readonly AlarmAuthority authority;
        private readonly ComboBox adapter = new ComboBox();
        private readonly TextBox groupKey = new TextBox();
        private readonly TextBox manualAddress = new TextBox();
        private readonly DataGridView table = new DataGridView();
        private readonly Label details = new Label();
        private readonly Label count = new Label();
        private readonly System.Windows.Forms.Timer clock = new System.Windows.Forms.Timer();
        private Button connect;
        private Button refresh;
        private Button ring;
        private Button zone;
        private Button ringGroup;
        private Button grant;
        private LanSession session;
        private string rendered = "";
        private readonly Stopwatch profileSaveClock = Stopwatch.StartNew();
        private long nextSaveAttempt;

        internal PanelForm(string profilePath)
        {
            string issue;
            profile = PanelProfile.Load(profilePath, out issue);
            try { authority = AlarmAuthority.Open(Path.GetDirectoryName(profilePath)); }
            catch (Exception error)
            {
                if (!(error is IOException) && !(error is CryptographicException) && !(error is UnauthorizedAccessException)) throw;
                details.Text = "Panelin alarm imza anahtarı açılamadı.";
            }
            Text = "Terminal Bul 0.7 · Windows";
            StartPosition = FormStartPosition.CenterScreen;
            MinimumSize = new Size(780, 570);
            ClientSize = new Size(1010, 650);
            BackColor = Canvas;
            Font = new Font("Segoe UI", 10);
            AutoScaleMode = AutoScaleMode.Font;

            var screen = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(23),
                ColumnCount = 1, RowCount = 6 };
            screen.RowStyles.Add(new RowStyle(SizeType.Absolute, 110));
            screen.RowStyles.Add(new RowStyle(SizeType.Absolute, 80));
            screen.RowStyles.Add(new RowStyle(SizeType.Absolute, 52));
            screen.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            screen.RowStyles.Add(new RowStyle(SizeType.Absolute, 50));
            screen.RowStyles.Add(new RowStyle(SizeType.Absolute, 32));
            Controls.Add(screen);

            var header = new Panel { Dock = DockStyle.Fill, BackColor = Color.FromArgb(18, 55, 41), Margin = new Padding(0, 0, 0, 12) };
            var title = Label("Terminal Bul", 23, Color.White, true);
            title.Location = new Point(19, 11);
            header.Controls.Add(title);
            count.Text = "Windows paneli   /   0 çevrimiçi";
            count.Location = new Point(22, 57);
            count.AutoSize = true;
            count.ForeColor = Color.FromArgb(185, 222, 203);
            header.Controls.Add(count);
            screen.Controls.Add(header, 0, 0);
            screen.Controls.Add(ConnectionRow(), 0, 1);
            screen.Controls.Add(ManualRow(), 0, 2);
            AddTable();
            screen.Controls.Add(table, 0, 3);

            var actions = Flow();
            ring = Button("Alarm çaldır", true, RingSelected);
            zone = Button("Bölgeyi düzenle", false, EditZone);
            ringGroup = Button("Çevrimiçileri çaldır", false, RingOnlineGroup);
            actions.Controls.Add(ring);
            actions.Controls.Add(ringGroup);
            actions.Controls.Add(zone);
            actions.Controls.Add(Button("Panel tanıtma kodu", false, ShowPanelCode));
            grant = Button("Yetki ver", false, GrantTerminal);
            actions.Controls.Add(grant);
            screen.Controls.Add(actions, 0, 4);

            details.Dock = DockStyle.Fill;
            details.TextAlign = ContentAlignment.MiddleLeft;
            details.ForeColor = Muted;
            if (authority != null) details.Text = issue ?? "Telefonlarda kullanılan grup anahtarını girip bağlan.";
            screen.Controls.Add(details, 0, 5);
            LoadAdapters();
            groupKey.Text = profile.Key ?? "";
            clock.Interval = 350;
            clock.Tick += delegate { Poll(); };
            clock.Start();
            Shown += delegate
            {
                if (issue == null && profile.Key != null && adapter.SelectedItem != null) ChangeConnection();
                Render();
            };
            FormClosed += delegate
            {
                clock.Stop();
                clock.Dispose();
                if (session != null) session.Dispose();
                if (authority != null) authority.Dispose();
            };
            Render();
        }

        private Control ConnectionRow()
        {
            var flow = Flow();
            adapter.Width = 205;
            adapter.DropDownStyle = ComboBoxStyle.DropDownList;
            adapter.AccessibleName = "Yerel ağ adaptörü";
            flow.Controls.Add(Field("Yerel ağ adaptörü", adapter));
            groupKey.Width = 174;
            groupKey.UseSystemPasswordChar = true;
            groupKey.MaxLength = 128;
            groupKey.AccessibleName = "Ortak grup anahtarı";
            flow.Controls.Add(Field("Ortak grup anahtarı", groupKey));
            connect = Button("Bağlan", true, ChangeConnection);
            connect.MinimumSize = new Size(137, 39);
            connect.Width = 137;
            flow.Controls.Add(LabeledButton(connect));
            flow.Controls.Add(LabeledButton(Button("Kopyala", false, CopyKey)));
            flow.Controls.Add(LabeledButton(Button("Ağları yenile", false, LoadAdapters)));
            return flow;
        }

        private Control ManualRow()
        {
            var flow = Flow();
            refresh = Button("Listeyi yenile", false, delegate { Network(delegate { session.Broadcast(); SetStatus("Ağdaki terminaller sorgulanıyor."); }); });
            flow.Controls.Add(refresh);
            manualAddress.AccessibleName = "Hedef cihazın IPv4 adresi";
            manualAddress.Width = 166;
            manualAddress.MaxLength = 15;
            manualAddress.Margin = new Padding(8, 9, 8, 7);
            manualAddress.KeyDown += delegate(object sender, KeyEventArgs args)
            {
                if (args.KeyCode != Keys.Enter) return;
                args.SuppressKeyPress = true;
                SearchByIp();
            };
            flow.Controls.Add(manualAddress);
            flow.Controls.Add(Button("IP ile ara", false, SearchByIp));
            return flow;
        }

        private void AddTable()
        {
            table.Dock = DockStyle.Fill;
            table.Margin = new Padding(0, 0, 0, 6);
            table.BackgroundColor = Surface;
            table.BorderStyle = BorderStyle.None;
            table.ReadOnly = true;
            table.AllowUserToAddRows = false;
            table.AllowUserToDeleteRows = false;
            table.AllowUserToResizeRows = false;
            table.MultiSelect = false;
            table.RowHeadersVisible = false;
            table.SelectionMode = DataGridViewSelectionMode.FullRowSelect;
            table.AutoSizeColumnsMode = DataGridViewAutoSizeColumnsMode.Fill;
            table.EnableHeadersVisualStyles = false;
            table.ColumnHeadersHeight = 42;
            table.RowTemplate.Height = 38;
            table.GridColor = Canvas;
            table.ColumnHeadersDefaultCellStyle.BackColor = Tint;
            table.ColumnHeadersDefaultCellStyle.ForeColor = Ink;
            table.DefaultCellStyle.ForeColor = Ink;
            table.DefaultCellStyle.SelectionBackColor = Accent;
            table.DefaultCellStyle.SelectionForeColor = Surface;
            table.AlternatingRowsDefaultCellStyle.BackColor = Canvas;
            Column("Cihaz", 23);
            Column("Bölge", 18);
            Column("IPv4", 16);
            Column("Pil", 9);
            Column("Durum", 15);
            Column("Son görülme", 14);
            Column("Alarm sonucu", 26);
            table.SelectionChanged += delegate { UpdateActions(); };
        }

        private void Column(string name, float width)
        {
            table.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = name, FillWeight = width,
                SortMode = DataGridViewColumnSortMode.NotSortable, MinimumWidth = 46 });
        }

        private void LoadAdapters()
        {
            if (session != null) { SetStatus("Ağ adaptörünü değiştirmek için bağlantıyı kes."); return; }
            LanAdapter previous = adapter.SelectedItem as LanAdapter;
            LanAdapter[] available;
            try { available = LanAdapter.Available(); }
            catch (System.Net.NetworkInformation.NetworkInformationException) { SetStatus("Ağ adaptörleri okunamadı."); return; }
            adapter.Items.Clear();
            foreach (LanAdapter item in available) adapter.Items.Add(item);
            string preferred = previous == null ? profile.AdapterId : previous.Id;
            int selected = Array.FindIndex(available, item => item.Id == preferred);
            if (available.Length > 0) adapter.SelectedIndex = selected < 0 ? 0 : selected;
            else SetStatus("Etkin IPv4 adaptörü bulunamadı. Ağı bağlayıp listeyi yenile.");
        }

        private void ChangeConnection()
        {
            if (session != null)
            {
                Disconnect("Bağlantı kesildi.");
                return;
            }
            LanAdapter selected = adapter.SelectedItem as LanAdapter;
            string key = groupKey.Text.Trim();
            if (selected == null) { SetStatus("Yerel ağ adaptörünü seç."); return; }
            if (key.Length < Wire.MinGroupKeyLength)
            {
                SetStatus("Cihazlarda kullanılan en az " + Wire.MinGroupKeyLength + " karakterli grup anahtarını gir.");
                groupKey.Focus();
                return;
            }
            LanSession opened = null;
            try
            {
                opened = new LanSession(selected, key, profile.Controller, profile.KnownFor(key), authority);
                opened.Broadcast();
                profile.SaveConnection(selected.Id, key);
                session = opened;
                opened = null;
                connect.Text = "Bağlantıyı kes";
                adapter.Enabled = false;
                groupKey.ReadOnly = true;
                SetStatus(selected.Address + " üzerinden aranıyor. Kayıtlı IP adresleri otomatik kontrol ediliyor.");
            }
            catch (SocketException error) { SetStatus("Yerel bağlantı açılamadı. Windows ağ hatası " + error.ErrorCode + "."); }
            catch (Exception error) { ReportStorageError(error); }
            finally { if (opened != null) opened.Dispose(); }
            Render();
        }

        private void CopyKey()
        {
            string key = groupKey.Text.Trim();
            if (key.Length < Wire.MinGroupKeyLength) { SetStatus("Önce ortak grup anahtarını gir."); return; }
            try { Clipboard.SetText(key); SetStatus("Grup anahtarı panoya kopyalandı."); }
            catch (System.Runtime.InteropServices.ExternalException) { SetStatus("Pano kullanılamadı."); }
        }

        private void SearchByIp()
        {
            IPAddress ip;
            string text = manualAddress.Text.Trim();
            if (text.Split('.').Length != 4 || !IPAddress.TryParse(text, out ip))
            {
                SetStatus("Telefonun Terminal Bul ekranında görünen IPv4 adresini gir.");
                return;
            }
            Network(delegate
            {
                SetStatus(session.Find(ip) ? ip + " adresine sorgu gönderildi."
                    : "IP adresi seçili yerel alt ağdaki başka bir cihaza ait olmalı.");
            });
        }

        private void RingSelected()
        {
            LanSession.Device device = SelectedDevice();
            if (device == null || session == null) return;
            if (MessageBox.Show(this, device.Name + " cihazında alarm çalsın mı?", "Alarm çaldır",
                MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.Yes) return;
            Network(delegate
            {
                SetStatus(session.Ring(device.Id) ? device.Name + " için alarm onayı bekleniyor."
                    : "Alarm gönderilemedi. Cihazın sonuç sütununu kontrol et.");
            });
            Render();
        }

        private void RingOnlineGroup()
        {
            if (session == null || session.DispatchingGroup) return;
            LanSession.Device[] devices = session.Devices.Where(session.CanRing)
                .OrderBy(device => device.Name, StringComparer.CurrentCultureIgnoreCase).ToArray();
            if (devices.Length < 2) return;
            string names = string.Join(", ", devices.Take(6).Select(device => device.Name));
            if (devices.Length > 6) names += " ve " + (devices.Length - 6) + " cihaz daha";
            string message = devices.Length + " çevrimiçi cihazda alarm çalsın mı?\r\n\r\n" + names;
            if (MessageBox.Show(this, message, "Toplu alarm", MessageBoxButtons.YesNo, MessageBoxIcon.Question,
                MessageBoxDefaultButton.Button2) != DialogResult.Yes || session == null) return;

            int count = session.QueueRings(devices.Select(device => device.Id));
            SetStatus(count == 0 ? "Bu cihazlar şu anda alarm almaya hazır değil."
                : count + " cihaz için alarm sıraya alındı. Sonuçlar her cihazın satırında gösterilir.");
            UpdateActions();
        }

        private void ShowPanelCode()
        {
            if (authority == null) { SetStatus("Panelin imza anahtarı açılamadı."); return; }
            using (var dialog = new Form { Text = "Panel tanıtma kodu", StartPosition = FormStartPosition.CenterParent,
                FormBorderStyle = FormBorderStyle.FixedDialog, MinimizeBox = false, MaximizeBox = false,
                ClientSize = new Size(470, 170), Font = Font, BackColor = Canvas })
            {
                var code = Label(authority.SetupCode(), 24, Accent, true);
                code.Location = new Point(17, 18);
                dialog.Controls.Add(code);
                var prompt = Label("İlk kurulumda bu kodu Terminal Bul uygulamasına bir kez yaz.\r\n"
                    + "Ardından panelde cihazı seçip buradan yetki verebilirsin.", 10, Muted, false);
                prompt.Location = new Point(19, 72);
                dialog.Controls.Add(prompt);
                var close = Button("Kapat", false, delegate { dialog.Close(); });
                close.Location = new Point(19, 124);
                dialog.Controls.Add(close);
                dialog.AcceptButton = close;
                dialog.CancelButton = close;
                dialog.ShowDialog(this);
            }
        }

        private void GrantTerminal()
        {
            LanSession.Device selected = SelectedDevice();
            if (session == null || selected == null || !session.IsOnline(selected)) return;
            if (!session.CanGrant(selected))
            {
                switch (selected.PanelState)
                {
                    case "CODE": SetStatus("Terminalin ilk kurulumunda bu panelin tanıtma kodunu girin."); break;
                    case "OTHER": SetStatus("Terminal başka bir Windows paneline eşleşmiş. APK’da Panel değiştir seçeneğini kullanın."); break;
                    default: SetStatus("Terminalin APK sürümünü 0.7’ye güncelleyin ve panel eşleşmesini bekleyin."); break;
                }
                return;
            }
            IPAddress address = selected.Address;
            using (var dialog = new Form { Text = "Terminale alarm yetkisi ver", StartPosition = FormStartPosition.CenterParent,
                FormBorderStyle = FormBorderStyle.FixedDialog, MinimizeBox = false, MaximizeBox = false,
                ClientSize = new Size(480, 191), Font = Font, BackColor = Canvas })
            {
                var info = Label(selected.Name + "  ·  " + address, 11, Ink, true);
                info.Location = new Point(17, 16);
                info.MaximumSize = new Size(445, 0);
                dialog.Controls.Add(info);
                var durationLabel = Label("Geçerlilik (gün)", 10, Muted, false);
                durationLabel.Location = new Point(17, 61);
                dialog.Controls.Add(durationLabel);
                var duration = new NumericUpDown { Location = new Point(17, 87), Width = 88, Minimum = 1, Maximum = 90, Value = 30 };
                dialog.Controls.Add(duration);
                var issue = Button("Yetki ata", true, delegate
                {
                    if (session == null || !session.Assign(selected, address, (int)duration.Value))
                    {
                        MessageBox.Show(dialog, "Atama başlayamadı. Terminalin mevcut bağlantısını ve satırdaki durumu kontrol edin.", "Yetki verilemedi");
                        return;
                    }
                    dialog.DialogResult = DialogResult.OK;
                });
                issue.Location = new Point(17, 130);
                dialog.Controls.Add(issue);
                dialog.AcceptButton = issue;
                if (dialog.ShowDialog(this) == DialogResult.OK)
                    SetStatus("Atama gönderildi. Sonucu terminal satırından takip edin.");
            }
        }

        private void EditZone()
        {
            LanSession.Device device = SelectedDevice();
            if (device == null) return;
            using (var dialog = new Form { Text = device.Name, StartPosition = FormStartPosition.CenterParent,
                FormBorderStyle = FormBorderStyle.FixedDialog, MinimizeBox = false, MaximizeBox = false,
                ClientSize = new Size(360, 139), Font = Font, BackColor = Canvas })
            {
                var label = Label("Bölge adı (örn. Depo A · Raf 12)", 10, Ink, false);
                label.Location = new Point(17, 16);
                dialog.Controls.Add(label);
                var value = new TextBox { Text = profile.Zone(device.Id), Location = new Point(18, 43),
                    Width = 323, MaxLength = 80, AccessibleName = "Bölge adı" };
                dialog.Controls.Add(value);
                var save = Button("Kaydet", true, delegate { dialog.DialogResult = DialogResult.OK; });
                save.Location = new Point(246, 86);
                dialog.Controls.Add(save);
                dialog.AcceptButton = save;
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                try
                {
                    profile.SaveZone(device.Id, value.Text.Trim());
                    SetStatus("Bölge bilgisi kaydedildi.");
                }
                catch (Exception error) { ReportStorageError(error); }
                Render();
            }
        }

        private void Poll()
        {
            if (session != null) Network(delegate { session.Tick(); });
            if (session != null && profileSaveClock.ElapsedMilliseconds >= nextSaveAttempt)
            {
                nextSaveAttempt = profileSaveClock.ElapsedMilliseconds + 2000;
                try { profile.Remember(session.Devices); }
                catch (Exception error)
                {
                    nextSaveAttempt += 8000;
                    ReportStorageError(error);
                }
            }
            Render();
        }

        private void Network(Action action)
        {
            if (session == null) { SetStatus("Önce yerel ağa bağlan."); return; }
            try { action(); }
            catch (SocketException error) { Disconnect("Yerel ağ bağlantısı kesildi. Windows ağ hatası " + error.ErrorCode + "."); }
        }

        private void Disconnect(string message)
        {
            if (session != null) session.Dispose();
            session = null;
            connect.Text = "Bağlan";
            adapter.Enabled = true;
            groupKey.ReadOnly = false;
            SetStatus(message);
            Render();
        }

        private void ReportStorageError(Exception error)
        {
            if (!(error is IOException) && !(error is UnauthorizedAccessException) && !(error is CryptographicException)) throw error;
            SetStatus("Windows ayar dosyası kaydedilemedi.");
        }

        private void Render()
        {
            var devices = session == null ? new LanSession.Device[0] : session.Devices
                .OrderByDescending(session.IsOnline).ThenBy(device => device.Name, StringComparer.CurrentCultureIgnoreCase)
                .ThenBy(device => device.Id).ToArray();
            var rows = devices.Select(device =>
            {
                bool isOnline = session.IsOnline(device);
                string status = isOnline ? "Çevrimiçi" : "Çevrimdışı";
                if (isOnline && device.HeardViaDirectQuery) status += " · IP";
                return new object[] { device.Name, profile.Zone(device.Id), device.Address.ToString(),
                    device.Battery < 0 ? "—" : "%" + device.Battery, status,
                    device.SeenAt.HasValue ? device.SeenAt.Value.ToString("HH:mm:ss") : "—", device.Result ?? "—" };
            }).ToArray();
            string signature = string.Join("\n", devices.Select((item, index) => item.Id + "\t" + string.Join("\t", rows[index])));
            count.Text = "Windows paneli   /   " + devices.Count(device => session.IsOnline(device)) + " çevrimiçi";
            if (signature != rendered)
            {
                rendered = signature;
                Guid? selection = table.SelectedRows.Count == 1 ? (Guid?)table.SelectedRows[0].Tag : null;
                table.Rows.Clear();
                int restoredRow = -1;
                for (int i = 0; i < devices.Length; i++)
                {
                    int row = table.Rows.Add(rows[i]);
                    table.Rows[row].Tag = devices[i].Id;
                    if (selection == devices[i].Id) restoredRow = row;
                }
                table.ClearSelection();
                if (restoredRow >= 0) table.Rows[restoredRow].Selected = true;
            }
            UpdateActions();
        }

        private LanSession.Device SelectedDevice()
        {
            if (session == null || table.SelectedRows.Count != 1
                || !(table.SelectedRows[0].Tag is Guid)) return null;
            Guid id = (Guid)table.SelectedRows[0].Tag;
            return session.Devices.FirstOrDefault(device => device.Id == id);
        }

        private void UpdateActions()
        {
            if (ring == null || ringGroup == null || zone == null || grant == null || refresh == null) return;
            LanSession.Device device = SelectedDevice();
            bool idle = session != null && !session.DispatchingGroup;
            ring.Enabled = idle && device != null && session.CanRing(device);
            ringGroup.Enabled = idle && session.Devices.Where(session.CanRing).Take(2).Count() == 2;
            zone.Enabled = device != null;
            grant.Enabled = authority != null && device != null && session.IsOnline(device) && !device.Assigning;
            refresh.Enabled = session != null;
        }

        private void SetStatus(string value) { details.Text = value; }

        private static Label Label(string text, float size, Color color, bool bold)
        {
            return new Label { AutoSize = true, Text = text, ForeColor = color,
                Font = new Font("Segoe UI", size, bold ? FontStyle.Bold : FontStyle.Regular) };
        }

        private static FlowLayoutPanel Flow()
        {
            return new FlowLayoutPanel { Dock = DockStyle.Fill, Margin = new Padding(0),
                WrapContents = false, FlowDirection = FlowDirection.LeftToRight };
        }

        private static Control Field(string label, Control field)
        {
            var block = new Panel { Width = field.Width + 1, Height = 64, Margin = new Padding(0, 0, 12, 0) };
            var title = Label(label, 10, Muted, false);
            title.Location = new Point(0, 1);
            field.Location = new Point(0, 28);
            block.Controls.Add(title);
            block.Controls.Add(field);
            return block;
        }

        private static Control LabeledButton(Button button)
        {
            var block = new Panel { Width = button.Width + 2, Height = 68, Margin = new Padding(0, 0, 7, 0) };
            button.Location = new Point(0, 23);
            block.Controls.Add(button);
            return block;
        }

        private static Button Button(string label, bool primary, Action action)
        {
            var button = new Button { Text = label, AutoSize = true, MinimumSize = new Size(92, 39),
                Padding = new Padding(8, 0, 8, 0), BackColor = primary ? Accent : Tint,
                ForeColor = primary ? Surface : Accent, FlatStyle = FlatStyle.Flat,
                Margin = new Padding(0, 3, 8, 3) };
            button.Width = Math.Max(92, TextRenderer.MeasureText(label, SystemFonts.MessageBoxFont).Width + 28);
            button.FlatAppearance.BorderSize = 0;
            button.Click += delegate { action(); };
            return button;
        }
    }

    internal sealed class PanelProfile
    {
        private readonly string path;
        private readonly System.Collections.Generic.Dictionary<Guid, string> zones =
            new System.Collections.Generic.Dictionary<Guid, string>();
        private Dictionary<Guid, KnownTerminal> known = new Dictionary<Guid, KnownTerminal>();
        internal Guid Controller = Guid.NewGuid();
        internal string Key;
        internal string AdapterId;

        internal static string DefaultPath
        {
            get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "TerminalBul", "WindowsPanel.xml"); }
        }

        private PanelProfile(string path) { this.path = path; }

        internal static PanelProfile Load(string path, out string issue)
        {
            var profile = new PanelProfile(path);
            issue = null;
            if (!File.Exists(path)) return profile;
            try
            {
                var root = XElement.Load(path);
                Guid id;
                if (Guid.TryParse((string)root.Attribute("controller"), out id)) profile.Controller = id;
                profile.AdapterId = (string)root.Attribute("adapter");
                foreach (XElement zone in root.Elements("zone"))
                    if (Guid.TryParse((string)zone.Attribute("id"), out id)) profile.zones[id] = zone.Value;
                foreach (XElement terminal in root.Elements("terminal").Take(LanSession.DeviceLimit))
                {
                    IPAddress address;
                    string name = (string)terminal.Attribute("name");
                    if (Guid.TryParse((string)terminal.Attribute("id"), out id) && id != Guid.Empty
                        && IPAddress.TryParse((string)terminal.Attribute("ipv4"), out address)
                        && address.AddressFamily == AddressFamily.InterNetwork
                        && !string.IsNullOrEmpty(name) && name.Length <= 40)
                        profile.known[id] = new KnownTerminal { Id = id, Name = name, Address = address };
                }
                string stored = (string)root.Element("key");
                if (!string.IsNullOrEmpty(stored))
                    profile.Key = Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(stored), null, DataProtectionScope.CurrentUser));
            }
            catch (Exception error)
            {
                if (!(error is IOException) && !(error is UnauthorizedAccessException)
                    && !(error is CryptographicException) && !(error is FormatException)
                    && !(error is System.Xml.XmlException)) throw;
                issue = "Önceki grup anahtarı okunamadı. Tekrar gir.";
            }
            return profile;
        }

        internal string Zone(Guid id)
        {
            string zone;
            return zones.TryGetValue(id, out zone) ? zone : "";
        }

        internal IEnumerable<KnownTerminal> KnownFor(string key)
        {
            return string.Equals(Key, key, StringComparison.Ordinal) ? known.Values.ToArray() : new KnownTerminal[0];
        }

        internal void SaveConnection(string adapterId, string key)
        {
            var retained = string.Equals(Key, key, StringComparison.Ordinal) ? known : new Dictionary<Guid, KnownTerminal>();
            Save(adapterId, key, zones, retained.Values);
            known = retained;
            AdapterId = adapterId;
            Key = key;
        }

        internal void Remember(IEnumerable<LanSession.Device> devices)
        {
            var updated = devices.Where(device => device.SeenAt.HasValue)
                .OrderByDescending(device => device.SeenAt).Take(LanSession.DeviceLimit)
                .ToDictionary(device => device.Id, device => new KnownTerminal {
                    Id = device.Id, Name = device.Name, Address = device.Address
                });
            foreach (KnownTerminal old in known.Values)
            {
                if (updated.Count >= LanSession.DeviceLimit) break;
                if (!updated.ContainsKey(old.Id)) updated.Add(old.Id, old);
            }
            if (updated.Count == known.Count && updated.All(pair => SameTerminal(pair.Value))) return;
            Save(AdapterId, Key, zones, updated.Values);
            known = updated;
        }

        private bool SameTerminal(KnownTerminal current)
        {
            KnownTerminal previous;
            return known.TryGetValue(current.Id, out previous)
                && previous.Name == current.Name && previous.Address.Equals(current.Address);
        }

        internal void SaveZone(Guid id, string zone)
        {
            var updated = new System.Collections.Generic.Dictionary<Guid, string>(zones);
            if (zone.Length == 0) updated.Remove(id);
            else updated[id] = zone;
            Save(AdapterId, Key, updated, known.Values);
            if (zone.Length == 0) zones.Remove(id);
            else zones[id] = zone;
        }

        private void Save(string adapterId, string key, Dictionary<Guid, string> entries, IEnumerable<KnownTerminal> terminals)
        {
            string savedKey = key == null ? "" : Convert.ToBase64String(
                ProtectedData.Protect(Encoding.UTF8.GetBytes(key), null, DataProtectionScope.CurrentUser));
            var root = new XElement("terminalBul", new XAttribute("controller", Controller),
                new XAttribute("adapter", adapterId ?? ""), new XElement("key", savedKey),
                entries.Select(entry => new XElement("zone", new XAttribute("id", entry.Key), entry.Value)),
                terminals.Select(terminal => new XElement("terminal", new XAttribute("id", terminal.Id),
                    new XAttribute("name", terminal.Name), new XAttribute("ipv4", terminal.Address))));
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
            try
            {
                root.Save(temp);
                if (File.Exists(path)) File.Replace(temp, path, null);
                else File.Move(temp, path);
            }
            finally { if (File.Exists(temp)) File.Delete(temp); }
        }
    }
}
