using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using JellySync.Core;

namespace JellySync.UI;

public sealed class SettingsPage : UserControl
{
    private readonly TextBlock folderText = Ui.Txt("", 15, wrap: TextWrapping.Wrap);
    private readonly TextBlock folderInfo = Ui.MutedText("", 13);
    private readonly TextBlock folderMessage = Ui.Txt("", 13, Theme.ErrorBrush);

    public SettingsPage()
    {
        var s = Settings.Current;
        var page = new StackPanel { Margin = new Thickness(32, 28, 32, 32) };
        page.Children.Add(Ui.Margin(Ui.Title("Settings"), 0, 0, 0, 20));

        // Download folder
        var folderButtons = Ui.Row(
            Ui.Btn("Change folder…", ChooseFolder, "PrimaryButton"),
            Ui.Margin(Ui.Btn("Open folder", OpenFolder), 8, 0, 0, 0),
            Ui.Margin(Ui.Btn("Use default", () => SetFolder(AppPaths.DefaultDownloadFolder), "TextButton"), 8, 0, 0, 0));
        folderButtons.Margin = new Thickness(0, 12, 0, 8);
        page.Children.Add(Ui.Card(Ui.Column(
            Ui.Heading("Download folder"),
            folderText,
            folderInfo,
            folderButtons,
            Ui.MutedText("Pick any folder, including one on an external drive. Movies and TV go into their own folders with readable names. " +
                         "Files already downloaded stay where they are; anything not yet downloaded goes to the new folder. " +
                         "If the drive isn't plugged in when a sync runs, nothing is changed."),
            folderMessage)));
        RefreshFolder();

        // Nightly sync
        page.Children.Add(Ui.Card(Ui.Column(
            Ui.Heading("Nightly sync"),
            Ui.SettingRow("Sync time", "Windows runs it at this time, or as soon as the PC is next on if it was off.",
                Ui.Stepper(s.SyncHour, 0, 23, v => ApplySchedule(x => x.SyncHour = v), format: Fmt.Hour)),
            Ui.SettingRow("Wake the PC to sync", "Wakes the PC from sleep at sync time (if Windows allows wake timers).",
                Ui.Toggle(s.WakeToSync, on => ApplySchedule(x => x.WakeToSync = on))),
            Ui.SettingRow("Only when plugged in", "On a laptop, skip the nightly sync while running on battery.",
                Ui.Toggle(s.OnlyOnAcPower, on => ApplySchedule(x => x.OnlyOnAcPower = on))),
            Ui.SettingRow("Start with Windows", "Keeps JellySync ready in the system tray.",
                Ui.Toggle(s.StartWithWindows, on => ApplySchedule(x => x.StartWithWindows = on))))));

        // Storage limit
        page.Children.Add(Ui.Card(Ui.Column(
            Ui.Heading("Storage limit"),
            Ui.SettingRow("Maximum space to use",
                "If everything won't fit, the next episode of each show gets space first, then the newest movies.",
                Ui.Stepper(s.CapGb, 0, 8000, v => Settings.Update(x => x.CapGb = v), step: 10, bigStep: 100,
                    format: v => v == 0 ? "No limit" : $"{v} GB")))));

        // Account
        page.Children.Add(Ui.Card(Ui.Column(
            Ui.Heading("Account"),
            Ui.Txt($"Signed in to {(string.IsNullOrEmpty(s.ServerName) ? "Jellyfin" : s.ServerName)} as {s.UserName}", 15),
            Ui.MutedText(s.ServerUrl),
            Ui.Margin(Ui.Row(Ui.Btn("Sign out", SignOut)), 0, 12, 0, 0))));

        var version = typeof(SettingsPage).Assembly.GetName().Version?.ToString(3) ?? "";
        page.Children.Add(Ui.MutedText($"JellySync for Windows {version} · data in {AppPaths.DataDir}", 12));

        Content = new ScrollViewer { Content = page, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
    }

    private static void ApplySchedule(Action<AppSettings> change)
    {
        Settings.Update(change);
        Scheduler.Apply();
    }

    private void RefreshFolder()
    {
        var folder = Store.DownloadFolder();
        folderText.Text = folder;
        long free = Native.FreeBytes(folder);
        bool connected = Store.DownloadFolderAvailable();
        folderInfo.Text = connected
            ? (free >= 0 ? $"{Fmt.Bytes(free)} free on this drive" : "")
            : "Not connected: plug the drive in before the next sync.";
        folderInfo.Foreground = connected ? Theme.Muted : Theme.ErrorBrush;
    }

    private void ChooseFolder()
    {
        var dialog = new OpenFolderDialog
        {
            Title = "Choose where JellySync saves movies and TV",
            Multiselect = false,
        };
        var current = Store.DownloadFolder();
        if (Directory.Exists(current)) dialog.InitialDirectory = current;
        if (dialog.ShowDialog(Window.GetWindow(this)) == true) SetFolder(dialog.FolderName);
    }

    private void SetFolder(string folder)
    {
        folderMessage.Text = "";
        try
        {
            Directory.CreateDirectory(folder);
            var test = Path.Combine(folder, ".jellysync-test");
            File.WriteAllText(test, "ok");
            File.Delete(test);
        }
        catch (Exception e)
        {
            folderMessage.Text = "JellySync can't save to that folder: " + e.Message;
            return;
        }
        Settings.Update(x => x.DownloadFolder = folder);
        RefreshFolder();
    }

    private static void OpenFolder()
    {
        var folder = Store.DownloadFolder();
        if (!Directory.Exists(folder))
        {
            MessageBox.Show("That folder isn't available right now.", "JellySync");
            return;
        }
        Process.Start(new ProcessStartInfo("explorer.exe", $"\"{folder}\"") { UseShellExecute = true });
    }

    private void SignOut()
    {
        var result = MessageBox.Show(
            "Sign out? The nightly sync stops. Downloads already on this PC stay until you sign in again and sync.",
            "JellySync", MessageBoxButton.OKCancel, MessageBoxImage.Question);
        if (result == MessageBoxResult.OK) App.Instance.SignOut();
    }
}
