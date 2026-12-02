using System.Diagnostics;
using System.Security;
using System.Text;
using Microsoft.Win32;

namespace JellySync.Core;

/// <summary>
/// Nightly sync through Windows Task Scheduler (so it can wake a sleeping PC and catch up
/// after a missed night), plus the optional "start with Windows" tray launch.
/// </summary>
public static class Scheduler
{
    private const string TaskName = "JellySync Nightly";
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValue = "JellySync";

    public static void Apply()
    {
        try
        {
            RegisterTask();
        }
        catch (Exception e)
        {
            Log.Error(e, "registering scheduled task");
        }
        try
        {
            SetStartWithWindows(Settings.Current.StartWithWindows);
        }
        catch (Exception e)
        {
            Log.Error(e, "start with Windows");
        }
    }

    public static void Remove()
    {
        try
        {
            RunSchtasks($"/Delete /TN \"{TaskName}\" /F");
            SetStartWithWindows(false);
        }
        catch (Exception e)
        {
            Log.Error(e, "removing schedule");
        }
    }

    private static void RegisterTask()
    {
        var s = Settings.Current;
        var exe = Environment.ProcessPath ?? throw new InvalidOperationException("Can't find JellySync.exe");
        var start = DateTime.Today.AddHours(s.SyncHour).ToString("yyyy-MM-dd'T'HH:mm:ss");
        var xml = $@"<?xml version=""1.0"" encoding=""UTF-16""?>
<Task version=""1.4"" xmlns=""http://schemas.microsoft.com/windows/2004/02/mit/task"">
  <RegistrationInfo>
    <Description>Downloads your latest Jellyfin movies and next episodes, and removes watched ones.</Description>
  </RegistrationInfo>
  <Triggers>
    <CalendarTrigger>
      <StartBoundary>{start}</StartBoundary>
      <Enabled>true</Enabled>
      <ScheduleByDay>
        <DaysInterval>1</DaysInterval>
      </ScheduleByDay>
    </CalendarTrigger>
  </Triggers>
  <Principals>
    <Principal id=""Author"">
      <LogonType>InteractiveToken</LogonType>
      <RunLevel>LeastPrivilege</RunLevel>
    </Principal>
  </Principals>
  <Settings>
    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
    <DisallowStartIfOnBatteries>{(s.OnlyOnAcPower ? "true" : "false")}</DisallowStartIfOnBatteries>
    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
    <AllowHardTerminate>true</AllowHardTerminate>
    <StartWhenAvailable>true</StartWhenAvailable>
    <RunOnlyIfNetworkAvailable>true</RunOnlyIfNetworkAvailable>
    <IdleSettings>
      <StopOnIdleEnd>false</StopOnIdleEnd>
      <RestartOnIdle>false</RestartOnIdle>
    </IdleSettings>
    <AllowStartOnDemand>true</AllowStartOnDemand>
    <Enabled>true</Enabled>
    <Hidden>false</Hidden>
    <RunOnlyIfIdle>false</RunOnlyIfIdle>
    <WakeToRun>{(s.WakeToSync ? "true" : "false")}</WakeToRun>
    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
    <Priority>7</Priority>
  </Settings>
  <Actions Context=""Author"">
    <Exec>
      <Command>{SecurityElement.Escape(exe)}</Command>
      <Arguments>--sync</Arguments>
    </Exec>
  </Actions>
</Task>";
        var tmp = Path.Combine(Path.GetTempPath(), "jellysync-task.xml");
        File.WriteAllText(tmp, xml, Encoding.Unicode);
        try
        {
            RunSchtasks($"/Create /TN \"{TaskName}\" /XML \"{tmp}\" /F");
        }
        finally
        {
            FileUtil.TryDelete(tmp);
        }
    }

    private static void RunSchtasks(string args)
    {
        var psi = new ProcessStartInfo("schtasks.exe", args)
        {
            CreateNoWindow = true,
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        using var p = Process.Start(psi);
        if (p == null) return;
        var output = p.StandardOutput.ReadToEnd();
        var error = p.StandardError.ReadToEnd();
        p.WaitForExit(15000);
        if (p.ExitCode != 0) Log.Info($"schtasks {args} failed ({p.ExitCode}): {error} {output}");
    }

    private static void SetStartWithWindows(bool enabled)
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKey, writable: true) ??
                        Registry.CurrentUser.CreateSubKey(RunKey, writable: true);
        if (key == null) return;
        if (enabled && Environment.ProcessPath is string exe)
        {
            key.SetValue(RunValue, $"\"{exe}\" --tray");
        }
        else
        {
            key.DeleteValue(RunValue, throwOnMissingValue: false);
        }
    }
}
