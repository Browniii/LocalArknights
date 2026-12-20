// LocalArknights-Setup.exe: the one small file people download.
// It asks "host or join", downloads only what that needs from official sources plus this
// project's GitHub release, sets everything up, makes a desktop shortcut and starts the launcher.
// Run it again any time to update (your accounts, settings and config are kept).
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace LocalArknightsSetup
{
    public class SetupForm : Form
    {
        const string Repo = "Browniii/LocalArknights";
        const string CoreZip = "https://github.com/" + Repo + "/releases/latest/download/LocalArknights-core.zip";
        const string PyVersion = "3.13.5";
        const string PyZip = "https://www.python.org/ftp/python/" + PyVersion + "/python-" + PyVersion + "-embed-amd64.zip";
        const string GetPip = "https://bootstrap.pypa.io/get-pip.py";
        const string PipPackages = "mitmproxy==12.3.1 Flask==3.1.3";
        const string JreZip = "https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jre/hotspot/normal/eclipse";
        const string MysqlVersion = "8.4.10";
        static readonly string[] MysqlZips =
        {
            "https://cdn.mysql.com/Downloads/MySQL-8.4/mysql-" + MysqlVersion + "-winx64.zip",
            "https://downloads.mysql.com/archives/get/p/23/file/mysql-" + MysqlVersion + "-winx64.zip",
        };
        const string CloudflaredExe = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe";

        // never replaced by an update: they hold your own data
        static readonly string[] KeepIfPresent =
        {
            "LocalArknights_rootlocation/config.json",
            "launcher_settings.ini",
        };

        readonly TextBox folder, url;
        readonly RadioButton rHost, rJoin;
        readonly CheckBox share;
        readonly Button go;
        readonly ProgressBar bar;
        readonly Label status;
        readonly TextBox log;

        public SetupForm()
        {
            Text = "LocalArknights Setup";
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(600, 520);
            BackColor = Color.FromArgb(15, 19, 26);
            ForeColor = Color.FromArgb(232, 237, 245);
            Font = new Font("Segoe UI", 9.5f);
            Color dim = Color.FromArgb(143, 155, 179), field = Color.FromArgb(9, 12, 17);

            Controls.Add(new Label { Text = "LOCAL ARKNIGHTS // SETUP", Font = new Font("Segoe UI", 13f, FontStyle.Bold), ForeColor = Color.FromArgb(34, 184, 207), Location = new Point(20, 16), AutoSize = true });
            Controls.Add(new Label { Text = "Downloads what's needed, sets it up, and puts a LocalArknights shortcut on your desktop.", ForeColor = dim, Location = new Point(22, 44), AutoSize = true, Font = new Font("Segoe UI", 8.5f) });

            Controls.Add(new Label { Text = "Install folder", Location = new Point(20, 78), AutoSize = true, ForeColor = dim });
            string exeDir = Path.GetDirectoryName(Application.ExecutablePath);
            string defaultDir = File.Exists(Path.Combine(exeDir, "LocalArknightsLauncher.exe")) ? exeDir : Path.Combine(exeDir, "LocalArknights");
            folder = new TextBox { Text = defaultDir, Location = new Point(22, 100), Size = new Size(470, 26), BackColor = field, ForeColor = Color.White, BorderStyle = BorderStyle.FixedSingle };
            Controls.Add(folder);
            var browse = Flat("Browse", 500, 98, 80);
            browse.Click += (s, e) => { using (var d = new FolderBrowserDialog { SelectedPath = folder.Text }) if (d.ShowDialog(this) == DialogResult.OK) folder.Text = Path.Combine(d.SelectedPath, "LocalArknights"); };
            Controls.Add(browse);

            rHost = new RadioButton { Text = "Host my own server on this PC  (about 500 MB download)", Location = new Point(22, 142), AutoSize = true, Checked = true };
            share = new CheckBox { Text = "Let friends join over the internet (free Cloudflare quick tunnel)", Location = new Point(42, 168), AutoSize = true, ForeColor = Color.FromArgb(185, 197, 217) };
            rJoin = new RadioButton { Text = "Join a friend's server  (about 150 MB download)", Location = new Point(22, 200), AutoSize = true };
            Controls.AddRange(new Control[] { rHost, share, rJoin });
            Controls.Add(new Label { Text = "Their server address", Location = new Point(42, 228), AutoSize = true, ForeColor = dim });
            url = new TextBox { Location = new Point(44, 250), Size = new Size(536, 26), BackColor = field, ForeColor = Color.White, BorderStyle = BorderStyle.FixedSingle, Enabled = false };
            Controls.Add(url);
            rJoin.CheckedChanged += (s, e) => { url.Enabled = rJoin.Checked; share.Enabled = rHost.Checked; };

            go = Flat("Install and start", 22, 292, 200);
            go.BackColor = Color.FromArgb(34, 184, 207);
            go.ForeColor = Color.FromArgb(9, 16, 23);
            go.Click += (s, e) => Start();
            Controls.Add(go);

            bar = new ProgressBar { Location = new Point(22, 338), Size = new Size(558, 10), Style = ProgressBarStyle.Continuous };
            Controls.Add(bar);
            status = new Label { Text = "", Location = new Point(20, 354), Size = new Size(560, 20), ForeColor = dim };
            Controls.Add(status);
            log = new TextBox { Location = new Point(22, 378), Size = new Size(558, 124), Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical, BackColor = field, ForeColor = Color.FromArgb(185, 197, 217), BorderStyle = BorderStyle.FixedSingle, Font = new Font("Consolas", 8.5f) };
            Controls.Add(log);

            LoadExisting(defaultDir);
        }

        void LoadExisting(string dir)
        {
            try
            {
                string ini = Path.Combine(dir, "launcher_settings.ini");
                if (!File.Exists(ini)) return;
                foreach (string l in File.ReadAllLines(ini))
                {
                    if (l.StartsWith("MODE=JOIN")) rJoin.Checked = true;
                    if (l.StartsWith("JOIN_URL=")) url.Text = l.Substring(9).Trim();
                    if (l.StartsWith("TUNNEL=QUICK")) share.Checked = true;
                }
                go.Text = "Update and start";
            }
            catch { }
        }

        static Button Flat(string text, int x, int y, int w)
        {
            var b = new Button { Text = text, Location = new Point(x, y), Size = new Size(w, 32), FlatStyle = FlatStyle.Flat, BackColor = Color.FromArgb(31, 39, 53), ForeColor = Color.White, Font = new Font("Segoe UI", 9f, FontStyle.Bold), Cursor = Cursors.Hand };
            b.FlatAppearance.BorderColor = Color.FromArgb(44, 54, 72);
            return b;
        }

        void Say(string text)
        {
            BeginInvoke((Action)(() => { status.Text = text; log.AppendText(text + Environment.NewLine); }));
        }

        void Progress(int pct)
        {
            BeginInvoke((Action)(() => bar.Value = Math.Max(0, Math.Min(100, pct))));
        }

        void Start()
        {
            string dir = folder.Text.Trim();
            bool host = rHost.Checked, quick = share.Checked;
            string join = url.Text.Trim().TrimEnd('/');
            if (!host)
            {
                if (join.Length == 0) { MessageBox.Show(this, "Paste your friend's server address first, for example https://ak.example.com", Text); return; }
                if (!join.Contains("://")) join = "https://" + join;
            }
            go.Enabled = false;
            Task.Run(() =>
            {
                try
                {
                    Install(dir, host, quick, join);
                    Say("Done. Starting LocalArknights...");
                    Progress(100);
                    Process.Start(new ProcessStartInfo { FileName = Path.Combine(dir, "LocalArknightsLauncher.exe"), WorkingDirectory = dir, UseShellExecute = true });
                    Thread.Sleep(1500);
                    BeginInvoke((Action)Close);
                }
                catch (Exception ex)
                {
                    Say("[ERROR] " + ex.Message);
                    BeginInvoke((Action)(() => { go.Enabled = true; MessageBox.Show(this, "Setup stopped:\r\n\r\n" + ex.Message + "\r\n\r\nYou can run Setup again; finished steps are skipped.", Text); }));
                }
            });
        }

        void Install(string dir, bool host, bool quick, string join)
        {
            ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; // TLS 1.2
            Directory.CreateDirectory(dir);
            string rt = Path.Combine(dir, "runtime");
            string dl = Path.Combine(rt, "downloads");
            Directory.CreateDirectory(dl);

            // 1. LocalArknights itself (always: this is also how updates arrive)
            Say("Downloading LocalArknights...");
            string core = Download(CoreZip, Path.Combine(dl, "LocalArknights-core.zip"), 0, 30, true);
            Say("Unpacking LocalArknights...");
            Unzip(core, dir, 0, KeepIfPresent);

            // 2. Python + mitmproxy (the proxy; host also runs the GM panel on it)
            string py = Path.Combine(rt, "python");
            if (!File.Exists(Path.Combine(py, @"Scripts\mitmdump.exe")))
            {
                Say("Downloading Python " + PyVersion + "...");
                string pz = Download(PyZip, Path.Combine(dl, "python-embed.zip"), 30, 35, false);
                Directory.CreateDirectory(py);
                Unzip(pz, py, 0, null);
                // let the embedded Python load installed packages
                foreach (string pth in Directory.GetFiles(py, "python*._pth"))
                    File.WriteAllText(pth, string.Join("\r\n", File.ReadAllLines(pth).Select(l => l.Trim() == "#import site" ? "import site" : l)) + "\r\nLib\\site-packages\r\n");
                string gp = Download(GetPip, Path.Combine(dl, "get-pip.py"), 35, 37, false);
                Say("Installing pip...");
                Run(Path.Combine(py, "python.exe"), "\"" + gp + "\" --no-warn-script-location", py);
                Say("Installing mitmproxy and Flask (a few minutes)...");
                Progress(40);
                Run(Path.Combine(py, "python.exe"), "-m pip install --no-warn-script-location " + PipPackages, py);
                if (!File.Exists(Path.Combine(py, @"Scripts\mitmdump.exe"))) throw new Exception("mitmproxy did not install (see the log above)");
            }
            Progress(55);

            if (host)
            {
                // 3. Java 21
                string jdk = Path.Combine(rt, "jdk21");
                if (!File.Exists(Path.Combine(jdk, @"bin\java.exe")))
                {
                    Say("Downloading Java 21 (Eclipse Temurin)...");
                    string jz = Download(JreZip, Path.Combine(dl, "jre21.zip"), 55, 65, false);
                    Unzip(jz, jdk, 1, null);
                }

                // 4. MySQL 8.4
                string mysql = Path.Combine(rt, "mysql");
                if (!File.Exists(Path.Combine(mysql, @"bin\mysqld.exe")))
                {
                    Say("Downloading MySQL " + MysqlVersion + " (the biggest part)...");
                    string mz = null;
                    Exception last = null;
                    foreach (string u in MysqlZips)
                    {
                        try { mz = Download(u, Path.Combine(dl, "mysql.zip"), 65, 92, false); break; }
                        catch (Exception ex) { last = ex; Say("  that mirror failed (" + ex.Message + "), trying the next..."); }
                    }
                    if (mz == null) throw last ?? new Exception("MySQL download failed");
                    Say("Unpacking MySQL...");
                    Unzip(mz, mysql, 1, null, n => n.EndsWith(".pdb") || n.Contains("/lib/debug/") || n.Contains("/lib/plugin/debug/") || n.Contains("/mecab/") || n.EndsWith(".lib"));
                }

                // 5. Cloudflare tunnel, if friends should join
                if (quick)
                {
                    string cf = Path.Combine(rt, @"cloudflared\cloudflared.exe");
                    if (!File.Exists(cf))
                    {
                        Directory.CreateDirectory(Path.GetDirectoryName(cf));
                        Say("Downloading cloudflared...");
                        Download(CloudflaredExe, cf, 92, 97, false);
                    }
                }
            }

            // 6. settings + shortcut
            WriteSettings(dir, host, quick, join);
            Shortcut(dir);
            Say("Cleaning up downloads...");
            try { Directory.Delete(dl, true); } catch { }
        }

        void WriteSettings(string dir, bool host, bool quick, string join)
        {
            string ini = Path.Combine(dir, "launcher_settings.ini");
            var keep = new System.Collections.Generic.List<string>();
            if (File.Exists(ini))
                keep.AddRange(File.ReadAllLines(ini).Where(l => !l.StartsWith("MODE=") && !l.StartsWith("JOIN_URL=") && !(host && l.StartsWith("TUNNEL=") && !l.StartsWith("TUNNEL=TOKEN"))));
            var lines = new System.Collections.Generic.List<string> { "MODE=" + (host ? "HOST" : "JOIN"), "JOIN_URL=" + (host ? "" : join) };
            if (host && !keep.Any(l => l.StartsWith("TUNNEL="))) lines.Add("TUNNEL=" + (quick ? "QUICK" : "OFF"));
            lines.AddRange(keep);
            File.WriteAllLines(ini, lines, new UTF8Encoding(false));
        }

        void Shortcut(string dir)
        {
            try
            {
                string desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
                Type t = Type.GetTypeFromProgID("WScript.Shell");
                object shell = Activator.CreateInstance(t);
                object lnk = t.InvokeMember("CreateShortcut", System.Reflection.BindingFlags.InvokeMethod, null, shell, new object[] { Path.Combine(desktop, "LocalArknights.lnk") });
                Type lt = lnk.GetType();
                lt.InvokeMember("TargetPath", System.Reflection.BindingFlags.SetProperty, null, lnk, new object[] { Path.Combine(dir, "LocalArknightsLauncher.exe") });
                lt.InvokeMember("WorkingDirectory", System.Reflection.BindingFlags.SetProperty, null, lnk, new object[] { dir });
                lt.InvokeMember("Description", System.Reflection.BindingFlags.SetProperty, null, lnk, new object[] { "LocalArknights" });
                lt.InvokeMember("Save", System.Reflection.BindingFlags.InvokeMethod, null, lnk, null);
                Say("Desktop shortcut made.");
            }
            catch (Exception ex) { Say("Could not make the desktop shortcut (" + ex.Message + ")."); }
        }

        string Download(string src, string dest, int from, int to, bool always)
        {
            if (!always && File.Exists(dest) && new FileInfo(dest).Length > 0) return dest;
            string part = dest + ".part";
            var req = (HttpWebRequest)WebRequest.Create(src);
            req.UserAgent = "LocalArknights-Setup";
            req.AllowAutoRedirect = true;
            req.Timeout = 60000;
            req.ReadWriteTimeout = 60000;
            using (var resp = (HttpWebResponse)req.GetResponse())
            using (var input = resp.GetResponseStream())
            using (var output = File.Create(part))
            {
                long total = resp.ContentLength, done = 0, lastTick = 0;
                var buf = new byte[1 << 16];
                int n;
                while ((n = input.Read(buf, 0, buf.Length)) > 0)
                {
                    output.Write(buf, 0, n);
                    done += n;
                    if (Environment.TickCount - lastTick > 250)
                    {
                        lastTick = Environment.TickCount;
                        if (total > 0) Progress(from + (int)((to - from) * done / total));
                        BeginInvoke((Action)(() => status.Text = string.Format("{0}  {1:0.0} / {2:0.0} MB", Path.GetFileName(dest), done / 1048576.0, total / 1048576.0)));
                    }
                }
            }
            if (File.Exists(dest)) File.Delete(dest);
            File.Move(part, dest);
            Progress(to);
            return dest;
        }

        /// <summary>Unzips, dropping the first <paramref name="strip"/> folder levels; never writes outside <paramref name="dest"/>.</summary>
        void Unzip(string zip, string dest, int strip, string[] keepIfPresent, Func<string, bool> skip = null)
        {
            string root = Path.GetFullPath(dest).TrimEnd('\\') + "\\";
            using (var z = ZipFile.OpenRead(zip))
            {
                foreach (var e in z.Entries)
                {
                    string name = e.FullName.Replace('\\', '/');
                    if (skip != null && skip(name)) continue;
                    string[] parts = name.Split('/');
                    if (parts.Length <= strip) continue;
                    string rel = string.Join("/", parts.Skip(strip));
                    if (rel.Length == 0) continue;
                    string target = Path.GetFullPath(Path.Combine(root, rel.Replace('/', '\\')));
                    if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase)) continue;
                    if (rel.EndsWith("/")) { Directory.CreateDirectory(target); continue; }
                    if (keepIfPresent != null && keepIfPresent.Contains(rel) && File.Exists(target)) continue;
                    Directory.CreateDirectory(Path.GetDirectoryName(target));
                    if (Path.GetFileName(target).Equals("LocalArknightsLauncher.exe", StringComparison.OrdinalIgnoreCase) && File.Exists(target))
                    {
                        // a running launcher can't be overwritten, but it can be renamed
                        string old = target + ".old";
                        try { if (File.Exists(old)) File.Delete(old); File.Move(target, old); } catch { }
                    }
                    e.ExtractToFile(target, true);
                }
            }
        }

        void Run(string exe, string args, string workDir)
        {
            var psi = new ProcessStartInfo { FileName = exe, Arguments = args, WorkingDirectory = workDir, UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
            using (var p = new Process { StartInfo = psi })
            {
                p.OutputDataReceived += (s, e) => { if (!string.IsNullOrEmpty(e.Data)) Say("  " + e.Data); };
                p.ErrorDataReceived += (s, e) => { if (!string.IsNullOrEmpty(e.Data)) Say("  " + e.Data); };
                p.Start();
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
                p.WaitForExit();
                if (p.ExitCode != 0) throw new Exception(Path.GetFileName(exe) + " failed (exit " + p.ExitCode + ")");
            }
        }

        [STAThread]
        public static void Main()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new SetupForm());
        }
    }
}
