using System.Windows;
using System.Windows.Controls;
using JellySync.Core;

namespace JellySync.UI;

/// <summary>Server address, then Quick Connect or username + password.</summary>
public sealed class LoginWindow : Window
{
    private readonly StackPanel body = new();
    private readonly TextBlock message = Ui.Txt("", 13, Theme.ErrorBrush);
    private readonly TextBox urlBox = new() { Text = Settings.Current.ServerUrl };
    private JellyfinClient? client;
    private string serverName = "";
    private CancellationTokenSource? quickConnect;

    public event Action? SignedIn;

    public LoginWindow()
    {
        Title = "JellySync: sign in";
        Width = 560;
        SizeToContent = SizeToContent.Height;
        ResizeMode = ResizeMode.CanMinimize;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Background = Theme.Bg;
        Theme.SetIcon(this);
        Native.UseDarkTitleBar(this);

        var card = Ui.Card(Ui.Column(
            Ui.Txt("JellySync", 30, weight: FontWeights.SemiBold),
            Ui.Margin(Ui.MutedText("Keeps your newest movies and the next episodes of your shows on this PC, ready to watch offline.", 14), 0, 4, 0, 20),
            body,
            Ui.Margin(message, 0, 12, 0, 0)), 32);
        card.Margin = new Thickness(24);
        Content = card;
        Closed += (_, _) => quickConnect?.Cancel();
        ShowServerStep();
    }

    private void ShowServerStep()
    {
        client = null;
        quickConnect?.Cancel();
        body.Children.Clear();
        body.Children.Add(Ui.Margin(Ui.Txt("Jellyfin server address", 15), 0, 0, 0, 6));
        body.Children.Add(urlBox);
        body.Children.Add(Ui.Margin(Ui.MutedText("For example http://192.168.1.20:8096", 12), 0, 4, 0, 16));
        var connect = Ui.Btn("Connect", () => _ = Connect(), "PrimaryButton");
        connect.HorizontalAlignment = HorizontalAlignment.Left;
        body.Children.Add(connect);
        urlBox.Focus();
    }

    private async Task Connect()
    {
        if (string.IsNullOrWhiteSpace(urlBox.Text)) return;
        message.Text = "";
        IsEnabled = false;
        try
        {
            var candidate = new JellyfinClient(urlBox.Text, Settings.Current.DeviceId);
            serverName = await candidate.PublicServerName();
            bool qc = await candidate.QuickConnectEnabled();
            client = candidate;
            ShowSignInStep(qc);
        }
        catch (Exception e)
        {
            message.Text = "Couldn't connect: " + e.Message;
        }
        finally
        {
            IsEnabled = true;
        }
    }

    private void ShowSignInStep(bool quickConnectAvailable)
    {
        body.Children.Clear();
        body.Children.Add(Ui.Margin(Ui.Txt($"Connected to {serverName}", 16, weight: FontWeights.SemiBold), 0, 0, 0, 12));

        if (quickConnectAvailable)
        {
            var qcArea = new StackPanel();
            var qcButton = Ui.Btn("Sign in with Quick Connect", () => _ = StartQuickConnect(qcArea));
            qcButton.HorizontalAlignment = HorizontalAlignment.Left;
            qcArea.Children.Add(qcButton);
            body.Children.Add(qcArea);
            body.Children.Add(Ui.Margin(Ui.MutedText("Or sign in with your password", 13), 0, 16, 0, 8));
        }

        var user = new TextBox();
        var password = new PasswordBox();
        body.Children.Add(Ui.Margin(Ui.Txt("Username", 14), 0, 0, 0, 4));
        body.Children.Add(user);
        body.Children.Add(Ui.Margin(Ui.Txt("Password", 14), 0, 10, 0, 4));
        body.Children.Add(password);

        var signIn = Ui.Btn("Sign in", () => _ = SignInWithPassword(user.Text.Trim(), password.Password), "PrimaryButton");
        var change = Ui.Margin(Ui.Btn("Change server", ShowServerStep, "TextButton"), 8, 0, 0, 0);
        body.Children.Add(Ui.Margin(Ui.Row(signIn, change), 0, 16, 0, 0));
        user.Focus();
    }

    private async Task SignInWithPassword(string user, string password)
    {
        var c = client;
        if (c == null || user.Length == 0) return;
        message.Text = "";
        IsEnabled = false;
        try
        {
            Finish(c, await c.AuthenticateByName(user, password));
        }
        catch (Exception e)
        {
            message.Text = "Sign-in failed: " + e.Message;
        }
        finally
        {
            IsEnabled = true;
        }
    }

    private async Task StartQuickConnect(StackPanel area)
    {
        var c = client;
        if (c == null) return;
        message.Text = "";
        quickConnect?.Cancel();
        var cts = new CancellationTokenSource();
        quickConnect = cts;
        try
        {
            var (secret, code) = await c.QuickConnectInitiate();
            area.Children.Clear();
            area.Children.Add(Ui.Txt("On your phone or another device, open Jellyfin → your profile → Quick Connect, and enter:", 14));
            area.Children.Add(Ui.Margin(Ui.Txt(code, 40, Theme.TextBrush, FontWeights.Bold), 0, 8, 0, 4));
            area.Children.Add(Ui.MutedText("Waiting for approval…", 13));
            for (int i = 0; i < 150 && !cts.IsCancellationRequested; i++)
            {
                await Task.Delay(2000, cts.Token);
                if (await c.QuickConnectAuthorized(secret))
                {
                    Finish(c, await c.AuthenticateWithQuickConnect(secret));
                    return;
                }
            }
            if (!cts.IsCancellationRequested) message.Text = "The Quick Connect code expired. Try again.";
        }
        catch (OperationCanceledException)
        {
            // window closed or server changed
        }
        catch (Exception e)
        {
            message.Text = "Quick Connect failed: " + e.Message;
        }
    }

    private void Finish(JellyfinClient c, AuthResult auth)
    {
        quickConnect?.Cancel();
        Settings.Update(s =>
        {
            s.ServerUrl = c.BaseUrl;
            s.Token = auth.Token;
            s.UserId = auth.UserId;
            s.UserName = auth.UserName;
            s.ServerName = serverName;
        });
        SignedIn?.Invoke();
    }
}
