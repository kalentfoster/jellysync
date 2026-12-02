using System.Windows;
using JellySync.Core;
using JellySync.UI;
using WinForms = System.Windows.Forms;

namespace JellySync;

/// <summary>
/// Tray app. Keeps running when its window is closed so the nightly sync (started by Windows
/// Task Scheduler with --sync) and the tray menu always have something to talk to.
/// </summary>
public sealed class App : Application
{
    private readonly bool startSync;
    private readonly bool startHidden;
    private WinForms.NotifyIcon? tray;
    private MainWindow? main;
    private LoginWindow? login;

    public static App Instance => (App)Current;

    public App(bool startSync, bool startHidden)
    {
        this.startSync = startSync;
        this.startHidden = startHidden;
        ShutdownMode = ShutdownMode.OnExplicitShutdown;
    }

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        AppPaths.Ensure();
        Log.Info("JellySync starting " + string.Join(' ', e.Args));
        DispatcherUnhandledException += (_, ex) =>
        {
            Log.Error(ex.Exception, "unhandled");
            MessageBox.Show("Something went wrong: " + ex.Exception.Message, "JellySync");
            ex.Handled = true;
        };
        AppDomain.CurrentDomain.UnhandledException += (_, ex) =>
        {
            if (ex.ExceptionObject is Exception err) Log.Error(err, "unhandled (background)");
        };

        Theme.Apply(this);
        Settings.Load();
        Store.Load();
        CreateTray();
        Signals.Listen(this);
        SyncEngine.Finished += r => Dispatcher.InvokeAsync(() => OnSyncFinished(r));

        if (!Settings.Current.IsSignedIn)
        {
            ShowLogin();
            return;
        }
        Scheduler.Apply();
        if (!startHidden) ShowMain();
        if (startSync) StartSync();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        if (tray != null)
        {
            tray.Visible = false;
            tray.Dispose();
        }
        base.OnExit(e);
    }

    private void CreateTray()
    {
        tray = new WinForms.NotifyIcon
        {
            Text = "JellySync",
            Icon = LoadTrayIcon(),
            Visible = true,
        };
        var menu = new WinForms.ContextMenuStrip();
        menu.Items.Add("Open JellySync", null, (_, _) => ShowMain());
        menu.Items.Add("Sync now", null, (_, _) => StartSync());
        menu.Items.Add(new WinForms.ToolStripSeparator());
        menu.Items.Add("Quit JellySync", null, (_, _) => Quit());
        tray.ContextMenuStrip = menu;
        tray.DoubleClick += (_, _) => ShowMain();
    }

    private static System.Drawing.Icon LoadTrayIcon()
    {
        try
        {
            var exe = Environment.ProcessPath;
            if (exe != null)
            {
                var icon = System.Drawing.Icon.ExtractAssociatedIcon(exe);
                if (icon != null) return icon;
            }
        }
        catch
        {
            // fall back below
        }
        return System.Drawing.SystemIcons.Application;
    }

    public void ShowMain()
    {
        if (!Settings.Current.IsSignedIn)
        {
            ShowLogin();
            return;
        }
        if (main == null)
        {
            main = new MainWindow();
            main.Closed += (_, _) =>
            {
                main = null;
                if (!Settings.Current.TrayHintShown)
                {
                    Settings.Update(s => s.TrayHintShown = true);
                    tray?.ShowBalloonTip(5000, "JellySync is still running",
                        "It stays in the system tray so the nightly sync can run. Right-click the icon to quit.",
                        WinForms.ToolTipIcon.Info);
                }
            };
        }
        main.Show();
        if (main.WindowState == WindowState.Minimized) main.WindowState = WindowState.Normal;
        main.Activate();
    }

    public void ShowLogin()
    {
        if (login == null)
        {
            var window = new LoginWindow();
            window.SignedIn += () =>
            {
                Scheduler.Apply();
                login = null;
                window.Close();
                ShowMain();
            };
            window.Closed += (_, _) =>
            {
                if (login == window) login = null;
                if (!Settings.Current.IsSignedIn && main == null) Quit();
            };
            login = window;
        }
        login.Show();
        login.Activate();
    }

    public void StartSync()
    {
        if (!Settings.Current.IsSignedIn) return;
        _ = SyncEngine.RunAsync();
    }

    public void SignOut()
    {
        SyncEngine.RequestStop();
        Scheduler.Remove();
        Settings.SignOut();
        var m = main;
        main = null;
        m?.Close();
        ShowLogin();
    }

    private void OnSyncFinished(LastSync r)
    {
        if (tray == null || (r.Ok && !r.Changed)) return;
        tray.ShowBalloonTip(6000, r.Ok ? "JellySync" : "JellySync: sync problem", r.Summary,
            r.Ok ? WinForms.ToolTipIcon.Info : WinForms.ToolTipIcon.Warning);
    }

    public void Quit()
    {
        SyncEngine.RequestStop();
        Shutdown();
    }
}

/// <summary>Lets a second launch (e.g. the nightly task's "--sync") hand over to the running app.</summary>
internal static class Signals
{
    public const string SyncEventName = "Local\\JellySync.SyncNow";
    public const string ShowEventName = "Local\\JellySync.Show";

    public static void Listen(App app)
    {
        var syncEvent = new EventWaitHandle(false, EventResetMode.AutoReset, SyncEventName);
        var showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, ShowEventName);
        var thread = new Thread(() =>
        {
            var handles = new WaitHandle[] { syncEvent, showEvent };
            while (true)
            {
                int which = WaitHandle.WaitAny(handles);
                app.Dispatcher.InvokeAsync(() =>
                {
                    if (which == 0) app.StartSync();
                    else app.ShowMain();
                });
            }
        })
        {
            IsBackground = true,
            Name = "JellySync signals",
        };
        thread.Start();
    }

    public static void Send(string name)
    {
        try
        {
            using var handle = EventWaitHandle.OpenExisting(name);
            handle.Set();
        }
        catch
        {
            // the running copy is still starting up; nothing else to do
        }
    }
}
