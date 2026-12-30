using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace RemoteMouseDesktop {
    public class MainForm : Form {
        private string _projectDir;
        private Process _serverProc;
        private bool _isOnline = false;
        private bool _isStarting = false;
        private string _localIp = "127.0.0.1";

        private Label _lblStatusDot;
        private Label _lblStatusText;
        private Button _btnToggle;
        private Label _lblUrl;
        private Label _lblHttpUrl;
        private Button _btnCopy;
        private PictureBox _picQr;
        private Label _lblQrHint;
        private CheckBox _chkMinimizeToTray;
        private NotifyIcon _trayIcon;
        private ToolStripMenuItem _trayToggleItem;
        private System.Windows.Forms.Timer _pollTimer;

        // Theme Colors
        private readonly Color BgPrimary = Color.FromArgb(10, 14, 23);
        private readonly Color BgCard = Color.FromArgb(19, 26, 41);
        private readonly Color BgSurface = Color.FromArgb(26, 35, 58);
        private readonly Color AccentCyan = Color.FromArgb(0, 229, 255);
        private readonly Color AccentGreen = Color.FromArgb(0, 230, 118);
        private readonly Color AccentRed = Color.FromArgb(255, 61, 113);
        private readonly Color TextPrimary = Color.White;
        private readonly Color TextSecondary = Color.FromArgb(148, 163, 184);

        public MainForm() {
            _projectDir = FindProjectDirectory();
            _localIp = GetBestLocalIp();

            InitializeComponent();
            InitializeTray();
            RenderQrCode("https://" + _localIp + ":3443");

            _pollTimer = new System.Windows.Forms.Timer();
            _pollTimer.Interval = 1500;
            _pollTimer.Tick += (s, e) => CheckServerStatusAsync();
            _pollTimer.Start();

            CheckServerStatusAsync();
        }

        private string FindProjectDirectory() {
            string exeDir = AppDomain.CurrentDomain.BaseDirectory;
            if (File.Exists(Path.Combine(exeDir, "server.js"))) return exeDir;
            DirectoryInfo parent = Directory.GetParent(exeDir.TrimEnd('\\'));
            if (parent != null && File.Exists(Path.Combine(parent.FullName, "server.js"))) return parent.FullName;
            string cwd = Environment.CurrentDirectory;
            if (File.Exists(Path.Combine(cwd, "server.js"))) return cwd;
            return @"d:\pg\web_app\mouse";
        }

        private string GetBestLocalIp() {
            string bestIp = "127.0.0.1";
            int bestScore = -1000;
            try {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces()) {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    string name = ni.Name.ToLower();
                    var props = ni.GetIPProperties();
                    foreach (UnicastIPAddressInformation ip in props.UnicastAddresses) {
                        if (ip.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string addr = ip.Address.ToString();
                        if (addr.StartsWith("127.")) continue;

                        int score = 0;
                        if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 || name.Contains("wi-fi") || name.Contains("wlan")) score += 100;
                        if (ni.NetworkInterfaceType == NetworkInterfaceType.Ethernet && !name.Contains("vethernet")) score += 80;
                        if (addr.StartsWith("192.168.")) score += 50;
                        else if (addr.StartsWith("10.")) score += 40;
                        if (name.Contains("vethernet") || name.Contains("virtual") || name.Contains("wsl") || name.Contains("vmware") || name.Contains("warp")) score -= 120;

                        if (score > bestScore) {
                            bestScore = score;
                            bestIp = addr;
                        }
                    }
                }
            } catch {}
            return bestIp;
        }

        private void InitializeComponent() {
            this.Text = "Web Remote Mouse";
            this.ClientSize = new Size(370, 485);
            this.FormBorderStyle = FormBorderStyle.FixedSingle;
            this.MaximizeBox = false;
            this.StartPosition = FormStartPosition.CenterScreen;
            this.BackColor = BgPrimary;
            this.ForeColor = TextPrimary;
            this.Font = new Font("Segoe UI", 9.5f, FontStyle.Regular);
            this.Icon = SystemIcons.Application;

            // Header Title
            Label lblTitle = new Label {
                Text = "WEB REMOTE MOUSE",
                Font = new Font("Segoe UI", 13f, FontStyle.Bold),
                ForeColor = AccentCyan,
                Location = new Point(20, 16),
                AutoSize = true
            };
            this.Controls.Add(lblTitle);

            Label lblSub = new Label {
                Text = "PC Server Launcher & Quick Connect",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = TextSecondary,
                Location = new Point(21, 41),
                AutoSize = true
            };
            this.Controls.Add(lblSub);

            // Status Card
            Panel pnlStatus = new Panel {
                Location = new Point(20, 68),
                Size = new Size(330, 108),
                BackColor = BgCard
            };
            this.Controls.Add(pnlStatus);

            _lblStatusDot = new Label {
                Text = "●",
                Font = new Font("Segoe UI", 12f, FontStyle.Bold),
                ForeColor = AccentRed,
                Location = new Point(14, 13),
                AutoSize = true
            };
            pnlStatus.Controls.Add(_lblStatusDot);

            _lblStatusText = new Label {
                Text = "SERVER OFFLINE",
                Font = new Font("Segoe UI", 10.5f, FontStyle.Bold),
                ForeColor = TextPrimary,
                Location = new Point(36, 15),
                AutoSize = true
            };
            pnlStatus.Controls.Add(_lblStatusText);

            _btnToggle = new Button {
                Text = "▶  Start Server",
                Location = new Point(14, 48),
                Size = new Size(302, 44),
                FlatStyle = FlatStyle.Flat,
                BackColor = AccentCyan,
                ForeColor = Color.Black,
                Font = new Font("Segoe UI", 10.5f, FontStyle.Bold),
                Cursor = Cursors.Hand
            };
            _btnToggle.FlatAppearance.BorderSize = 0;
            _btnToggle.Click += (s, e) => ToggleServer();
            pnlStatus.Controls.Add(_btnToggle);

            // Connection & QR Card
            Panel pnlConnect = new Panel {
                Location = new Point(20, 188),
                Size = new Size(330, 255),
                BackColor = BgCard
            };
            this.Controls.Add(pnlConnect);

            Label lblConnTitle = new Label {
                Text = "SCAN QR OR OPEN ON MOBILE",
                Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
                ForeColor = TextSecondary,
                Location = new Point(14, 12),
                AutoSize = true
            };
            pnlConnect.Controls.Add(lblConnTitle);

            _picQr = new PictureBox {
                Location = new Point(95, 36),
                Size = new Size(140, 140),
                BackColor = Color.White,
                SizeMode = PictureBoxSizeMode.Zoom
            };
            pnlConnect.Controls.Add(_picQr);

            _lblQrHint = new Label {
                Text = "Wi-Fi IP: " + _localIp,
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = TextSecondary,
                Location = new Point(14, 182),
                Size = new Size(302, 18),
                TextAlign = ContentAlignment.MiddleCenter
            };
            pnlConnect.Controls.Add(_lblQrHint);

            _lblUrl = new Label {
                Text = "https://" + _localIp + ":3443",
                Font = new Font("Consolas", 9.5f, FontStyle.Bold),
                ForeColor = AccentCyan,
                Location = new Point(14, 203),
                Size = new Size(232, 24),
                TextAlign = ContentAlignment.MiddleLeft
            };
            pnlConnect.Controls.Add(_lblUrl);

            _btnCopy = new Button {
                Text = "Copy",
                Location = new Point(252, 202),
                Size = new Size(64, 26),
                FlatStyle = FlatStyle.Flat,
                BackColor = BgSurface,
                ForeColor = TextPrimary,
                Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
                Cursor = Cursors.Hand
            };
            _btnCopy.FlatAppearance.BorderColor = Color.FromArgb(60, 255, 255, 255);
            _btnCopy.Click += (s, e) => {
                try {
                    Clipboard.SetText(_lblUrl.Text);
                    _btnCopy.Text = "Copied!";
                    var t = new System.Windows.Forms.Timer { Interval = 1200 };
                    t.Tick += (ts, te) => { _btnCopy.Text = "Copy"; t.Stop(); t.Dispose(); };
                    t.Start();
                } catch {}
            };
            pnlConnect.Controls.Add(_btnCopy);

            _lblHttpUrl = new Label {
                Text = "HTTP fallback: http://" + _localIp + ":3000",
                Font = new Font("Segoe UI", 8f),
                ForeColor = TextSecondary,
                Location = new Point(14, 230),
                Size = new Size(302, 18),
                TextAlign = ContentAlignment.MiddleLeft
            };
            pnlConnect.Controls.Add(_lblHttpUrl);

            // Footer options
            _chkMinimizeToTray = new CheckBox {
                Text = "Minimize to System Tray when closed",
                Checked = true,
                ForeColor = TextSecondary,
                Font = new Font("Segoe UI", 8.5f),
                Location = new Point(22, 454),
                AutoSize = true
            };
            this.Controls.Add(_chkMinimizeToTray);

            this.FormClosing += (s, e) => {
                if (_chkMinimizeToTray.Checked && e.CloseReason == CloseReason.UserClosing) {
                    e.Cancel = true;
                    this.Hide();
                    _trayIcon.ShowBalloonTip(1500, "Web Remote Mouse", "Running in System Tray", ToolTipIcon.Info);
                } else {
                    CleanupOnExit();
                }
            };
        }

        private void InitializeTray() {
            ContextMenuStrip menu = new ContextMenuStrip();
            ToolStripMenuItem openItem = new ToolStripMenuItem("Open Launcher", null, (s, e) => {
                this.Show();
                this.WindowState = FormWindowState.Normal;
                this.Activate();
            });
            _trayToggleItem = new ToolStripMenuItem("Start Server", null, (s, e) => ToggleServer());
            ToolStripMenuItem exitItem = new ToolStripMenuItem("Exit & Stop Server", null, (s, e) => {
                _chkMinimizeToTray.Checked = false;
                CleanupOnExit();
                Application.Exit();
            });

            menu.Items.Add(openItem);
            menu.Items.Add(_trayToggleItem);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(exitItem);

            _trayIcon = new NotifyIcon {
                Icon = SystemIcons.Application,
                Text = "Web Remote Mouse",
                Visible = true,
                ContextMenuStrip = menu
            };
            _trayIcon.DoubleClick += (s, e) => {
                this.Show();
                this.WindowState = FormWindowState.Normal;
                this.Activate();
            };
        }

        private void RenderQrCode(string url) {
            ThreadPool.QueueUserWorkItem(_ => {
                try {
                    string js = string.Format(
                        "const QR=require('qrcode-terminal/vendor/QRCode');const L=require('qrcode-terminal/vendor/QRCode/QRErrorCorrectLevel');const q=new QR(-1,L.M);q.addData('{0}');q.make();const n=q.getModuleCount();let out='';for(let r=0;r<n;r++){{for(let c=0;c<n;c++)out+=q.isDark(r,c)?'1':'0';out+='\\n';}}process.stdout.write(out);",
                        url.Replace("'", "")
                    );
                    ProcessStartInfo psi = new ProcessStartInfo("node", "-e \"" + js + "\"") {
                        WorkingDirectory = _projectDir,
                        UseShellExecute = false,
                        RedirectStandardOutput = true,
                        CreateNoWindow = true
                    };
                    using (Process p = Process.Start(psi)) {
                        string output = p.StandardOutput.ReadToEnd();
                        p.WaitForExit(3000);
                        string[] rows = output.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
                        if (rows.Length > 10) {
                            int n = rows.Length;
                            int scale = Math.Max(2, 132 / n);
                            int pad = 6;
                            int size = n * scale + pad * 2;
                            Bitmap bmp = new Bitmap(size, size);
                            using (Graphics g = Graphics.FromImage(bmp)) {
                                g.Clear(Color.White);
                                for (int r = 0; r < n; r++) {
                                    for (int c = 0; c < rows[r].Length; c++) {
                                        if (rows[r][c] == '1') {
                                            g.FillRectangle(Brushes.Black, pad + c * scale, pad + r * scale, scale, scale);
                                        }
                                    }
                                }
                            }
                            this.BeginInvoke((Action)(() => { _picQr.Image = bmp; }));
                        }
                    }
                } catch {}
            });
        }

        private bool IsPortOpen(int port) {
            try {
                using (TcpClient client = new TcpClient()) {
                    var result = client.BeginConnect("127.0.0.1", port, null, null);
                    bool success = result.AsyncWaitHandle.WaitOne(TimeSpan.FromMilliseconds(200));
                    if (!success) return false;
                    client.EndConnect(result);
                    return true;
                }
            } catch {
                return false;
            }
        }

        private void CheckServerStatusAsync() {
            ThreadPool.QueueUserWorkItem(_ => {
                bool online = IsPortOpen(3443) || IsPortOpen(3000);
                try {
                    this.BeginInvoke((Action)(() => UpdateStatusUi(online)));
                } catch {}
            });
        }

        private void UpdateStatusUi(bool online) {
            _isOnline = online;
            if (online) _isStarting = false;

            if (_isStarting) {
                _lblStatusDot.ForeColor = Color.FromArgb(255, 170, 0);
                _lblStatusText.Text = "STARTING SERVER...";
                _btnToggle.Text = "Starting...";
                _btnToggle.BackColor = BgSurface;
                _btnToggle.ForeColor = TextSecondary;
                _trayToggleItem.Text = "Starting...";
            } else if (online) {
                _lblStatusDot.ForeColor = AccentGreen;
                _lblStatusText.Text = "SERVER ONLINE (READY)";
                _btnToggle.Text = "■  Stop Server";
                _btnToggle.BackColor = AccentRed;
                _btnToggle.ForeColor = Color.White;
                _trayToggleItem.Text = "Stop Server";
                _trayIcon.Text = "Web Remote Mouse (Online)";
            } else {
                _lblStatusDot.ForeColor = AccentRed;
                _lblStatusText.Text = "SERVER OFFLINE";
                _btnToggle.Text = "▶  Start Server";
                _btnToggle.BackColor = AccentCyan;
                _btnToggle.ForeColor = Color.Black;
                _trayToggleItem.Text = "Start Server";
                _trayIcon.Text = "Web Remote Mouse (Offline)";
            }
        }

        private void ToggleServer() {
            if (_isOnline || _isStarting) {
                StopServer();
            } else {
                StartServer();
            }
        }

        private string FindNodeExe() {
            string pf = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "nodejs", "node.exe");
            if (File.Exists(pf)) return pf;
            return "node";
        }

        private void EnsureControllerExe() {
            string exePath = Path.Combine(_projectDir, "bin", "controller.exe");
            string csPath = Path.Combine(_projectDir, "bin", "controller.cs");
            if (!File.Exists(exePath) && File.Exists(csPath)) {
                try {
                    string fwDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), @"Microsoft.NET\Framework64\v4.0.30319");
                    string csc = Path.Combine(fwDir, "csc.exe");
                    if (File.Exists(csc)) {
                        string args = string.Format(
                            "/nologo /optimize /r:\"{0}\\WPF\\UIAutomationClient.dll\" /r:\"{0}\\WPF\\UIAutomationTypes.dll\" /r:\"{0}\\WPF\\WindowsBase.dll\" /out:\"{1}\" \"{2}\"",
                            fwDir, exePath, csPath
                        );
                        ProcessStartInfo psi = new ProcessStartInfo(csc, args) {
                            WorkingDirectory = _projectDir,
                            UseShellExecute = false,
                            CreateNoWindow = true
                        };
                        using (Process p = Process.Start(psi)) {
                            p.WaitForExit(10000);
                        }
                    }
                } catch {}
            }
        }

        private void StartServer() {
            if (!File.Exists(Path.Combine(_projectDir, "server.js"))) {
                MessageBox.Show("server.js not found in: " + _projectDir, "Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
                return;
            }
            _isStarting = true;
            UpdateStatusUi(false);

            ThreadPool.QueueUserWorkItem(_ => {
                try {
                    EnsureControllerExe();
                    string nodeExe = FindNodeExe();
                    ProcessStartInfo psi = new ProcessStartInfo(nodeExe, "server.js") {
                        WorkingDirectory = _projectDir,
                        UseShellExecute = false,
                        CreateNoWindow = true,
                        WindowStyle = ProcessWindowStyle.Hidden
                    };
                    _serverProc = Process.Start(psi);
                } catch (Exception ex) {
                    this.BeginInvoke((Action)(() => {
                        _isStarting = false;
                        UpdateStatusUi(false);
                        MessageBox.Show("Failed to start server: " + ex.Message, "Error", MessageBoxButtons.OK, MessageBoxIcon.Error);
                    }));
                }
            });
        }

        private void StopServer() {
            _isStarting = false;
            try {
                if (_serverProc != null && !_serverProc.HasExited) {
                    _serverProc.Kill();
                }
            } catch {}
            _serverProc = null;

            // Stop any running server.js (node.exe only) or controller.exe
            ThreadPool.QueueUserWorkItem(_ => {
                try {
                    foreach (var p in Process.GetProcessesByName("controller")) {
                        try { p.Kill(); } catch {}
                    }
                    ProcessStartInfo psi = new ProcessStartInfo("powershell",
                        "-NoProfile -Command \"Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'node.exe' -and $_.CommandLine -like '*server.js*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }\"") {
                        UseShellExecute = false,
                        CreateNoWindow = true
                    };
                    using (Process p = Process.Start(psi)) {
                        p.WaitForExit(3000);
                    }
                } catch {}
                try {
                    this.BeginInvoke((Action)(() => UpdateStatusUi(false)));
                } catch {}
            });
        }

        private void CleanupOnExit() {
            try { _pollTimer.Stop(); } catch {}
            try { _trayIcon.Visible = false; _trayIcon.Dispose(); } catch {}
        }

        [STAThread]
        static void Main() {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }
    }
}
