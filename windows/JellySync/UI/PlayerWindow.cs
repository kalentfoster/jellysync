using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using JellySync.Core;
using LibVLCSharp.WPF;
using Vlc = LibVLCSharp.Shared;

namespace JellySync.UI;

/// <summary>
/// Plays downloaded files with VLC and records how far you got, so Jellyfin learns what you've
/// watched (sent straight away if online, otherwise at the next sync). Later downloaded episodes
/// of the same show play on automatically.
/// </summary>
public sealed class PlayerWindow : Window
{
    private static Vlc.LibVLC? libVlc;

    private static Vlc.LibVLC LibVlc
    {
        get
        {
            if (libVlc == null)
            {
                Vlc.Core.Initialize();
                libVlc = new Vlc.LibVLC("--no-video-title-show");
            }
            return libVlc;
        }
    }

    private const string IconPlay = "";
    private const string IconPause = "";
    private const string IconFullScreen = "";
    private const string IconExitFullScreen = "";
    private const string IconNext = "";
    private const string IconClose = "";

    private readonly VideoView view = new() { Background = Brushes.Black };
    private readonly Vlc.MediaPlayer player;
    private readonly List<Download> playlist;
    private readonly long firstStartMs;
    private Vlc.Media? media;
    private int index;

    private readonly Grid overlay;
    private readonly Border topBar;
    private readonly Border controls;
    private readonly Slider seek;
    private readonly TextBlock timeText;
    private readonly TextBlock titleText;
    private readonly Button playPause;
    private readonly Button nextButton;
    private readonly Button fullscreenButton;
    private readonly DispatcherTimer uiTimer;
    private readonly DispatcherTimer saveTimer;
    private readonly DispatcherTimer hideTimer;

    private bool seeking;
    private bool menuOpen;
    private bool fullscreen;
    private bool closing;
    private WindowState savedState = WindowState.Normal;

    public PlayerWindow(Download first)
    {
        Title = first.DisplayTitle;
        Width = 1280;
        Height = 760;
        MinWidth = 640;
        MinHeight = 400;
        Background = Brushes.Black;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Theme.SetIcon(this);
        Native.UseDarkTitleBar(this);

        playlist = BuildPlaylist(first);
        firstStartMs = first.Played ? 0 : first.PositionTicks / 10_000;
        player = new Vlc.MediaPlayer(LibVlc);

        // ---- overlay controls ----
        titleText = Ui.Txt(first.DisplayTitle, 18, Brushes.White, FontWeights.SemiBold, TextWrapping.NoWrap);
        topBar = new Border
        {
            VerticalAlignment = VerticalAlignment.Top,
            Padding = new Thickness(24, 16, 24, 40),
            Background = new LinearGradientBrush(Color.FromArgb(0xB0, 0, 0, 0), Color.FromArgb(0, 0, 0, 0), 90),
            Child = titleText,
        };

        seek = new Slider { Minimum = 0, Maximum = 1, IsMoveToPointEnabled = true, Focusable = false, Margin = new Thickness(0, 0, 0, 6) };
        seek.PreviewMouseDown += (_, _) => seeking = true;
        seek.PreviewMouseUp += (_, _) =>
        {
            if (player.Length > 0) player.Time = (long)seek.Value;
            seeking = false;
        };

        timeText = Ui.Txt("0:00 / 0:00", 14, Brushes.White, wrap: TextWrapping.NoWrap);
        timeText.VerticalAlignment = VerticalAlignment.Center;
        timeText.Margin = new Thickness(12, 0, 0, 0);

        playPause = PlayerButton(IconPause, TogglePause, "Play / pause (Space)");
        var back = PlayerButton("−10s", () => SeekBy(-10_000), "Back 10 seconds (←)", icon: false);
        var forward = PlayerButton("+30s", () => SeekBy(30_000), "Forward 30 seconds", icon: false);
        Button? audio = null;
        Button? subtitles = null;
        audio = PlayerButton("Audio", () => ShowTrackMenu(audio!, isAudio: true), "Audio track", icon: false);
        subtitles = PlayerButton("Subtitles", () => ShowTrackMenu(subtitles!, isAudio: false), "Subtitles", icon: false);
        nextButton = PlayerButton(IconNext, PlayNext, "Next episode (N)");
        fullscreenButton = PlayerButton(IconFullScreen, ToggleFullscreen, "Full screen (F)");
        var close = PlayerButton(IconClose, Close, "Close (Esc)");

        var buttonsRow = new Grid();
        buttonsRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        buttonsRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var left = Ui.Row(playPause, back, forward, timeText);
        var right = Ui.Row(audio, subtitles, nextButton, fullscreenButton, close);
        Grid.SetColumn(right, 1);
        buttonsRow.Children.Add(left);
        buttonsRow.Children.Add(right);

        controls = new Border
        {
            VerticalAlignment = VerticalAlignment.Bottom,
            Padding = new Thickness(24, 40, 24, 14),
            Background = new LinearGradientBrush(Color.FromArgb(0, 0, 0, 0), Color.FromArgb(0xCC, 0, 0, 0), 90),
            Child = Ui.Column(seek, buttonsRow),
        };

        // Nearly transparent (not fully) so the overlay still receives mouse movement.
        overlay = new Grid { Background = new SolidColorBrush(Color.FromArgb(1, 0, 0, 0)), Focusable = true };
        overlay.Children.Add(topBar);
        overlay.Children.Add(controls);
        overlay.MouseMove += (_, _) => ShowControls();
        overlay.MouseLeftButtonDown += (_, e) =>
        {
            overlay.Focus();
            if (e.ClickCount == 2) ToggleFullscreen();
        };
        overlay.KeyDown += (_, e) => HandleKey(e);
        PreviewKeyDown += (_, e) => HandleKey(e);

        view.Content = overlay;
        Content = view;

        // ---- timers ----
        uiTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(500) };
        uiTimer.Tick += (_, _) => UpdateUi();
        saveTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(10) };
        saveTimer.Tick += (_, _) => Save();
        hideTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(3) };
        hideTimer.Tick += (_, _) => HideControls();

        // VLC raises events on its own threads: hop to the UI thread, never call VLC from inside them.
        player.EndReached += (_, _) => Dispatcher.InvokeAsync(OnEnded);
        player.EncounteredError += (_, _) => Dispatcher.InvokeAsync(() =>
            MessageBox.Show(this, "This file couldn't be played.", "JellySync"));

        view.Loaded += (_, _) =>
        {
            if (view.MediaPlayer != null) return;
            view.MediaPlayer = player;
            PlayIndex(0, firstStartMs);
            uiTimer.Start();
            saveTimer.Start();
            ShowControls();
        };
        Closing += (_, _) => Cleanup();
    }

    private static Button PlayerButton(string content, Action onClick, string tip, bool icon = true)
    {
        var b = new Button
        {
            Content = content,
            Style = Theme.StyleOf("PlayerButton"),
            Focusable = false,
            ToolTip = tip,
            Foreground = Brushes.White,
            Background = Brushes.Transparent,
            Margin = new Thickness(2, 0, 2, 0),
        };
        if (icon)
        {
            b.FontFamily = new FontFamily("Segoe MDL2 Assets");
            b.FontSize = 18;
        }
        else
        {
            b.FontSize = 14;
        }
        b.Click += (_, _) => onClick();
        return b;
    }

    /// <summary>The chosen item, then any later downloaded, unwatched episodes of the same show.</summary>
    private static List<Download> BuildPlaylist(Download first)
    {
        if (!first.IsEpisode || first.SeriesId == null) return new List<Download> { first };
        var episodes = Store.Downloads
            .Where(d => d.SeriesId == first.SeriesId && d.Status == DownloadStatus.Done && File.Exists(d.FilePath))
            .OrderBy(d => d.Season ?? 0)
            .ThenBy(d => d.Episode ?? 0)
            .ToList();
        int start = episodes.FindIndex(d => d.Id == first.Id);
        if (start < 0) return new List<Download> { first };
        var list = new List<Download> { first };
        list.AddRange(episodes.Skip(start + 1).Where(d => !d.Played));
        return list;
    }

    private void PlayIndex(int i, long fromMs)
    {
        index = i;
        var d = playlist[i];
        Title = d.DisplayTitle;
        titleText.Text = d.DisplayTitle;
        nextButton.Visibility = i < playlist.Count - 1 ? Visibility.Visible : Visibility.Collapsed;
        var old = media;
        media = new Vlc.Media(LibVlc, d.FilePath, Vlc.FromType.FromPath);
        if (fromMs > 5000) media.AddOption($":start-time={fromMs / 1000}");
        player.Play(media);
        old?.Dispose();
    }

    private void OnEnded()
    {
        if (closing) return;
        var d = playlist[index];
        Store.RecordPlayback(d.Id, d.RunTimeTicks, true);
        if (index + 1 < playlist.Count) PlayIndex(index + 1, 0);
        else Close();
    }

    private void PlayNext()
    {
        if (index + 1 >= playlist.Count) return;
        Save();
        var next = playlist[index + 1];
        PlayIndex(index + 1, next.Played ? 0 : next.PositionTicks / 10_000);
    }

    private void Save()
    {
        if (closing && media == null) return;
        long time = player.Time;
        long length = player.Length;
        if (time <= 0 || length <= 0) return;
        Store.RecordPlayback(playlist[index].Id, time * 10_000, time >= length * 0.9);
    }

    private void UpdateUi()
    {
        long length = player.Length;
        long time = player.Time;
        if (length > 0 && !seeking)
        {
            seek.Maximum = length;
            seek.Value = Math.Clamp(time, 0, length);
        }
        timeText.Text = $"{Fmt.Clock(time)} / {Fmt.Clock(length)}";
        playPause.Content = player.IsPlaying ? IconPause : IconPlay;
    }

    private void TogglePause()
    {
        if (player.State == Vlc.VLCState.Ended || player.State == Vlc.VLCState.Stopped)
        {
            PlayIndex(index, 0);
        }
        else
        {
            player.Pause();
        }
        ShowControls();
    }

    private void SeekBy(long deltaMs)
    {
        long length = player.Length;
        if (length <= 0) return;
        player.Time = Math.Clamp(player.Time + deltaMs, 0, Math.Max(0, length - 1000));
        ShowControls();
    }

    private void ShowTrackMenu(Button anchor, bool isAudio)
    {
        var menu = new ContextMenu { PlacementTarget = anchor, Placement = PlacementMode.Top };
        var tracks = isAudio ? player.AudioTrackDescription : player.SpuDescription;
        int current = isAudio ? player.AudioTrack : player.Spu;
        if (tracks == null || tracks.Length == 0)
        {
            menu.Items.Add(new MenuItem { Header = isAudio ? "No audio tracks" : "No subtitles", IsEnabled = false });
        }
        else
        {
            foreach (var t in tracks)
            {
                int id = t.Id;
                var item = new MenuItem
                {
                    Header = string.IsNullOrEmpty(t.Name) ? $"Track {id}" : t.Name,
                    IsCheckable = true,
                    IsChecked = id == current,
                };
                item.Click += (_, _) =>
                {
                    if (isAudio) player.SetAudioTrack(id);
                    else player.SetSpu(id);
                };
                menu.Items.Add(item);
            }
        }
        menu.Closed += (_, _) => menuOpen = false;
        menuOpen = true;
        menu.IsOpen = true;
    }

    private void ToggleFullscreen()
    {
        if (!fullscreen)
        {
            savedState = WindowState;
            WindowStyle = WindowStyle.None;
            ResizeMode = ResizeMode.NoResize;
            if (WindowState == WindowState.Maximized) WindowState = WindowState.Normal;
            WindowState = WindowState.Maximized;
            fullscreen = true;
            fullscreenButton.Content = IconExitFullScreen;
        }
        else
        {
            WindowStyle = WindowStyle.SingleBorderWindow;
            ResizeMode = ResizeMode.CanResize;
            WindowState = savedState;
            fullscreen = false;
            fullscreenButton.Content = IconFullScreen;
        }
        ShowControls();
    }

    private void HandleKey(KeyEventArgs e)
    {
        switch (e.Key)
        {
            case Key.Space:
                TogglePause();
                break;
            case Key.Left:
                SeekBy(-10_000);
                break;
            case Key.Right:
                SeekBy(10_000);
                break;
            case Key.Up:
                player.Volume = Math.Min(200, player.Volume + 10);
                break;
            case Key.Down:
                player.Volume = Math.Max(0, player.Volume - 10);
                break;
            case Key.F:
            case Key.F11:
                ToggleFullscreen();
                break;
            case Key.N:
                PlayNext();
                break;
            case Key.Escape:
                if (fullscreen) ToggleFullscreen();
                else Close();
                break;
            default:
                return;
        }
        e.Handled = true;
        ShowControls();
    }

    private void ShowControls()
    {
        controls.Visibility = Visibility.Visible;
        topBar.Visibility = Visibility.Visible;
        overlay.Cursor = null;
        hideTimer.Stop();
        hideTimer.Start();
    }

    private void HideControls()
    {
        hideTimer.Stop();
        if (!player.IsPlaying || menuOpen || controls.IsMouseOver)
        {
            hideTimer.Start();
            return;
        }
        controls.Visibility = Visibility.Collapsed;
        topBar.Visibility = Visibility.Collapsed;
        overlay.Cursor = Cursors.None;
    }

    private void Cleanup()
    {
        if (closing) return;
        closing = true;
        uiTimer.Stop();
        saveTimer.Stop();
        hideTimer.Stop();
        Save();
        var p = player;
        var m = media;
        media = null;
        try
        {
            p.Stop();
        }
        catch (Exception e)
        {
            Log.Error(e, "stopping player");
        }
        ThreadPool.QueueUserWorkItem(_ =>
        {
            try
            {
                p.Dispose();
                m?.Dispose();
            }
            catch (Exception e)
            {
                Log.Error(e, "disposing player");
            }
        });
        SyncEngine.FlushInBackground();
    }
}
